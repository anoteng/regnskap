"""
Transaction Deduplication Module

Handles detection of duplicate transactions using multi-level strategy:
1. External transaction ID (fastest)
2. Hash-based matching (main strategy)
3. Fuzzy matching (future enhancement)
"""

import hashlib
import re
from decimal import Decimal
from datetime import date, timedelta
from typing import Optional
from sqlalchemy.orm import Session
from sqlalchemy import and_, or_, func

from backend.app.models import (
    Transaction,
    JournalEntry,
    BankTransaction,
    TransactionSource,
)


# An id shaped like 2026-02-05-0: a date and a place in that day's list.
# Enable Banking falls back to it when the bank supplies no reference of its
# own. A position is not an identity — insert an earlier entry and every
# number after it shifts.
_POSITIONAL_ID = re.compile(r"^\d{4}-\d{2}-\d{2}-\d+$")

# SpareBank 1 encrypts its entry reference and documents the consequence in
# its own API specification: "Encrypted transaction id. The id is not
# persistent, and may change over sessions." Measured, it is worse than that:
# two fetches two seconds apart returned 17 transactions with 17 new ids, all
# 176 bytes, sharing nothing but the prefix.
_ENCRYPTED_ID_PREFIX = "enc!!"


def id_survives_a_refetch(external_id: Optional[str]) -> bool:
    """Whether the bank's id still names the same transaction tomorrow.

    Bank Norwegian's does: a plain sequence number, verified against eight
    months of stored rows and two consecutive live fetches, 58 of 58 alike.
    SpareBank 1's does not, by the bank's own documentation.

    A missing id is treated as volatile, since nothing can be keyed on it.
    """
    if not external_id:
        return False
    if external_id.startswith(_ENCRYPTED_ID_PREFIX):
        return False
    return not _POSITIONAL_ID.match(external_id)


class TransactionDeduplicator:
    """
    Handle transaction deduplication across multiple sources.

    Prevents importing the same transaction multiple times from:
    - Multiple bank syncs of same date range
    - CSV import + bank sync
    - Manual entry + bank sync
    """

    @staticmethod
    def generate_hash(
        transaction_date: date,
        amount: Decimal,
        description: str,
        reference: Optional[str] = None
    ) -> str:
        """
        Generate deduplication hash from transaction attributes.

        Uses MD5 for speed (not security). Hash is deterministic so
        same transaction always generates same hash.

        Args:
            transaction_date: Transaction date
            amount: Transaction amount
            description: Transaction description
            reference: Optional reference number

        Returns:
            32-character hex MD5 hash

        Example:
            >>> hash1 = TransactionDeduplicator.generate_hash(
            ...     date(2024, 1, 15),
            ...     Decimal("123.45"),
            ...     "Coffee Shop",
            ...     "REF123"
            ... )
            >>> # Same transaction will always generate same hash
        """
        # Normalize inputs to ensure consistent hashing
        date_str = transaction_date.isoformat()  # YYYY-MM-DD
        amount_str = f"{amount:.2f}"  # Always 2 decimals
        desc_normalized = description.strip().lower()[:200]  # Truncate, lowercase
        ref_normalized = (reference or '').strip().lower()[:100]

        # Create hash input string
        hash_input = f"{date_str}|{amount_str}|{desc_normalized}|{ref_normalized}"

        # Generate MD5 hash (fast, not cryptographic)
        return hashlib.md5(hash_input.encode()).hexdigest()

    @staticmethod
    def find_duplicate_transaction(
        db: Session,
        ledger_id: int,
        bank_account_id: int,
        dedup_hash: str,
        transaction_date: date,
        amount: Decimal
    ) -> Optional[Transaction]:
        """
        Check if transaction already exists in the system.

        Only manual and imported entries are candidates. Deduplication exists to
        stop a bank transaction from landing on top of one the user already
        keyed in or imported from CSV — never to reconcile the bank against
        itself, where repeated identical purchases are ordinary and the unique
        constraint on external_id already prevents a double fetch.

        Searches existing transactions by:
        1. Same ledger
        2. Same bank account (via journal entries)
        3. Not itself from a bank sync
        4. Similar date (±3 days for booking/value date differences)
        5. Same amount
        6. Matching hash (description/reference similarity)

        Args:
            db: Database session
            ledger_id: Ledger to search in
            bank_account_id: Bank account's GL account ID
            dedup_hash: Hash to match against
            transaction_date: Transaction date
            amount: Transaction amount

        Returns:
            Matching Transaction if found, None otherwise

        Example:
            >>> duplicate = TransactionDeduplicator.find_duplicate_transaction(
            ...     db, ledger_id=1, bank_account_id=5,
            ...     dedup_hash="abc123...", transaction_date=date.today(),
            ...     amount=Decimal("100.00")
            ... )
            >>> if duplicate:
            ...     print(f"Already imported as transaction #{duplicate.id}")
        """
        # Search in date range (±3 days for booking vs value date differences)
        date_from = transaction_date - timedelta(days=3)
        date_to = transaction_date + timedelta(days=3)

        # Find transactions with matching amount in date range
        # Must have journal entry for the specific bank account
        candidates = db.query(Transaction).join(
            JournalEntry,
            JournalEntry.transaction_id == Transaction.id
        ).filter(
            and_(
                Transaction.ledger_id == ledger_id,
                JournalEntry.account_id == bank_account_id,
                Transaction.source != TransactionSource.BANK_SYNC,
                Transaction.transaction_date >= date_from,
                Transaction.transaction_date <= date_to,
                or_(
                    JournalEntry.debit == abs(amount),
                    JournalEntry.credit == abs(amount)
                )
            )
        ).all()

        # For each candidate, generate hash and compare
        for tx in candidates:
            # Generate hash for existing transaction
            tx_hash = TransactionDeduplicator.generate_hash(
                tx.transaction_date,
                amount,  # Use same amount (sign doesn't matter)
                tx.description,
                tx.reference
            )

            # If hashes match, it's a duplicate
            if tx_hash == dedup_hash:
                return tx

        return None

    @staticmethod
    def find_renamed(
        db: Session,
        bank_connection_id: int,
        incoming: "list[dict]",
        batch_hashes: "set[str]",
        max_days: int = 3,
    ) -> "dict[int, BankTransaction]":
        """Held rows the bank has re-sent under a new text, keyed by index in `incoming`.

        For a bank without a lasting id the hash is all we recognise a
        transaction by, and the hash covers the text. Banks rewrite that
        text: DNB shortens "Lønn  386795016, …" to "Lønn, …" the day after
        booking, and SpareBank 1 changed every line on 3 December 2026
        ("30.11 CIRCLE K …", card details, fixed æøå), at times moving the
        date to the day of purchase. Each rewrite came in again as new.

        A rewrite shows itself in two ways at once: a held row is missing
        from the fetch although its date lies inside what was fetched, and a
        row nobody has seen arrives with the same amount a few days off. Two
        identical purchases cannot fake this - both would be in the fetch,
        so neither held row would be missing.

        `incoming` are the new rows only (dicts with date, amount,
        description), in order. Each held row is paired at most once, with
        the nearest date first and the most words in common as tie-break.
        """
        dated = [tx for tx in incoming if tx.get('date')]
        if not dated:
            return {}
        window_from = min(tx['date'] for tx in dated)
        window_to = max(tx['date'] for tx in dated)

        held = db.query(BankTransaction).filter(
            BankTransaction.bank_connection_id == bank_connection_id,
            BankTransaction.transaction_date >= window_from - timedelta(days=max_days),
            BankTransaction.transaction_date <= window_to + timedelta(days=max_days),
        ).all()
        # Only a row that should have come back, and did not
        vanished = [
            row for row in held
            if row.dedup_hash not in batch_hashes
            and window_from <= row.transaction_date <= window_to
        ]
        if not vanished:
            return {}

        def words(text: Optional[str]) -> set:
            return {w for w in re.findall(r"[a-zæøå]{3,}", (text or "").lower())}

        pairs = []
        for i, tx in enumerate(incoming):
            if not tx.get('date'):
                continue
            for row in vanished:
                if Decimal(str(row.amount)) != Decimal(str(tx['amount'])):
                    continue
                gap = abs((row.transaction_date - tx['date']).days)
                if gap > max_days:
                    continue
                common = len(words(row.description) & words(tx.get('description')))
                pairs.append((gap, -common, i, row.id, row))

        matched: dict = {}
        used_rows = set()
        for gap, _, i, row_id, row in sorted(pairs, key=lambda p: p[:4]):
            if i in matched or row_id in used_rows:
                continue
            matched[i] = row
            used_rows.add(row_id)
        return matched

    @staticmethod
    def count_existing_by_hash(
        db: Session,
        bank_connection_id: int,
        hashes: "set[str]"
    ) -> "dict[str, int]":
        """How many times we already hold each hash on this connection.

        For a bank whose id does not survive a refetch — see
        id_survives_a_refetch — the unique constraint on
        external_transaction_id never fires, and the same purchase is
        imported again every night.

        Counting is what then tells a repeated purchase apart from a repeated
        fetch. Four identical tram tickets bought on one day arrive as four
        records in every fetch; we keep four. The next night's fetch reports
        the same four and we already have four, so none is imported. Buy a
        fifth and the fetch reports five against our four, and exactly one
        is new.

        A hash covers date|amount|description|reference, so every row sharing
        one also shares its date. A sliding fetch window therefore cannot
        split a hash across days and throw the count off.

        This is a fallback, not the normal path. Where the id holds, the sync
        leaves counting alone and lets the unique constraint do the work,
        which is exact per transaction rather than per hash.
        """
        if not hashes:
            return {}

        rows = db.query(
            BankTransaction.dedup_hash,
            func.count(BankTransaction.id)
        ).filter(
            and_(
                BankTransaction.bank_connection_id == bank_connection_id,
                BankTransaction.dedup_hash.in_(hashes)
            )
        ).group_by(BankTransaction.dedup_hash).all()

        return {h: n for h, n in rows}

    @staticmethod
    def check_duplicate_bank_transaction(
        db: Session,
        bank_connection_id: int,
        external_id: str,
        reference: Optional[str] = None,
        transaction_date: Optional[date] = None,
        amount: Optional[Decimal] = None
    ) -> Optional[BankTransaction]:
        """
        Check if bank transaction was already fetched.

        Uses two strategies:
        1. external_id — the bank's own id, protected by a unique constraint
        2. reference + date + amount — catches Norwegian eFaktura payments that the
           bank returns twice: once as "Betaling til ACCOUNTNO" and once as
           "eFaktura: INVOICEID/MerchantName". Same reference/KID, different description.

        Deliberately does NOT match on dedup_hash on its own. The hash is
        date|amount|description|reference, so four identical tram tickets bought
        on one day hash alike, and a plain hash lookup would silently drop three
        of them. Where the bank's id is volatile, repeated fetches are caught by
        counting instead, in count_existing_by_hash, which the sync applies
        across the whole batch before it reaches this check.

        Args:
            db: Database session
            bank_connection_id: Bank connection ID
            external_id: External transaction ID from provider
            reference: Optional payment reference/KID
            transaction_date: Optional transaction date
            amount: Optional transaction amount

        Returns:
            Existing BankTransaction if found, None otherwise
        """
        # Check by external_id (fastest, unique constraint)
        existing = db.query(BankTransaction).filter(
            and_(
                BankTransaction.bank_connection_id == bank_connection_id,
                BankTransaction.external_transaction_id == external_id
            )
        ).first()

        if existing:
            return existing

        # Check by reference + date + amount to catch eFaktura duplicates.
        # Norwegian banks return eFaktura payments as two separate records with
        # the same KID/reference but different descriptions.
        if reference and transaction_date is not None and amount is not None:
            existing = db.query(BankTransaction).filter(
                and_(
                    BankTransaction.bank_connection_id == bank_connection_id,
                    BankTransaction.reference == reference,
                    BankTransaction.transaction_date == transaction_date,
                    BankTransaction.amount == amount
                )
            ).first()

        return existing

    @staticmethod
    def mark_as_duplicate(
        db: Session,
        bank_transaction_id: int,
        duplicate_transaction_id: int
    ):
        """
        Mark a bank transaction as duplicate of existing transaction.

        Updates the bank_transaction record to indicate it was already
        imported or manually created.

        Args:
            db: Database session
            bank_transaction_id: BankTransaction to mark as duplicate
            duplicate_transaction_id: Existing Transaction it duplicates
        """
        bank_tx = db.query(BankTransaction).get(bank_transaction_id)
        if bank_tx:
            bank_tx.import_status = 'DUPLICATE'
            bank_tx.imported_transaction_id = duplicate_transaction_id
            db.commit()
