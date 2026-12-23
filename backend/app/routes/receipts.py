from starlette.concurrency import run_in_threadpool
from fastapi import APIRouter, Depends, HTTPException, UploadFile, File, Form
from fastapi.responses import Response
from sqlalchemy.orm import Session, undefer
from sqlalchemy import func
from typing import List, Optional
from datetime import date, datetime, timedelta
from decimal import Decimal
import base64
import json
from pathlib import Path

from backend.database import get_db
from ..models import Account, AccountType, Receipt, User, Ledger, Transaction, JournalEntry, ReceiptStatus, AttachmentType, UserSubscription, SubscriptionPlan, SubscriptionTier, UserMonthlyUsage, SubscriptionStatus
from ..schemas import Receipt as ReceiptSchema, ReceiptCreate, Transaction as TransactionSchema
from ..auth import get_current_active_user, get_current_ledger, get_user_from_query_token, get_ledger_from_query
from ..subscriptions import active_subscription, resolve_ai_api_key, storage_status
from ..payment_refs import digits_only
from ..planned_transactions import (
    sync_planned_from_receipt,
    mark_planned_matched,
    reopen_planned_for_receipt,
)
from ..models import PlannedTransaction, PlannedTransactionStatus
from ..models import BankAccount, BankAccountType
from ..posting_suggestions import suggestions_for_vendor
from backend.config import get_settings

router = APIRouter(prefix="/receipts", tags=["receipts"])

ALLOWED_EXTENSIONS = {'.jpg', '.jpeg', '.png', '.pdf', '.heic'}
MAX_FILE_SIZE = 10 * 1024 * 1024  # 10MB
IMAGE_MAX_PIXELS = 2048           # Resize to max 2048px on longest side
IMAGE_MAX_BYTES = 2 * 1024 * 1024 # Target max 2 MB stored (well under Anthropic 5 MB base64 limit)
CREDIT_NOTE_WINDOW_DAYS = 30        # How far after the invoice date a refund is looked for


def compress_image(data: bytes, mime_type: str) -> tuple:
    """Resize and compress image to stay within IMAGE_MAX_BYTES.
    Returns (compressed_bytes, new_mime_type). Falls back to original on error."""
    try:
        from PIL import Image
        import io

        img = Image.open(io.BytesIO(data))

        # Strip EXIF rotation and apply orientation
        try:
            from PIL import ImageOps
            img = ImageOps.exif_transpose(img)
        except Exception:
            pass

        # JPEG requires RGB
        if img.mode in ('RGBA', 'P', 'LA'):
            img = img.convert('RGB')
        elif img.mode != 'RGB':
            img = img.convert('RGB')

        # Downscale if needed
        w, h = img.size
        if max(w, h) > IMAGE_MAX_PIXELS:
            scale = IMAGE_MAX_PIXELS / max(w, h)
            img = img.resize((int(w * scale), int(h * scale)), Image.LANCZOS)

        # Try progressively lower quality until under the size limit
        for quality in [85, 75, 65, 50]:
            buf = io.BytesIO()
            img.save(buf, format='JPEG', quality=quality, optimize=True)
            compressed = buf.getvalue()
            if len(compressed) <= IMAGE_MAX_BYTES:
                return compressed, 'image/jpeg'

        return compressed, 'image/jpeg'
    except Exception:
        return data, mime_type


def check_subscription_limits(user: User, ledger: Ledger, db: Session):
    """Check if user can upload based on subscription limits"""
    subscription = active_subscription(user, db)

    if not subscription or subscription.plan.tier == SubscriptionTier.FREE:
        raise HTTPException(
            status_code=403,
            detail=(
                "Vedlegg krever Basic (10 kr/mnd) eller Premium. "
                "Se Abonnement i innstillingene."
            )
        )

    plan = subscription.plan

    if plan.max_documents is not None:
        document_count = db.query(func.count(Receipt.id)).filter(
            Receipt.ledger_id == ledger.id
        ).scalar()

        if document_count >= plan.max_documents:
            raise HTTPException(
                status_code=403,
                detail=f"Du har nådd maksgrensen på {plan.max_documents} bilag for {plan.name}-abonnementet. Oppgrader for å laste opp flere."
            )

    if plan.max_monthly_uploads is not None:
        now = datetime.utcnow()
        usage = db.query(UserMonthlyUsage).filter(
            UserMonthlyUsage.user_id == user.id,
            UserMonthlyUsage.year == now.year,
            UserMonthlyUsage.month == now.month
        ).first()

        if usage and usage.upload_count >= plan.max_monthly_uploads:
            raise HTTPException(
                status_code=403,
                detail=f"Du har nådd månedens grense på {plan.max_monthly_uploads} opplastinger for {plan.name}-abonnementet. Oppgrader for ubegrenset opplasting."
            )


def check_storage(user: User, db: Session, new_bytes: int, replacing_bytes: int = 0):
    """Refuse an upload that would take the user past their storage limit.

    Files already stored stay readable; only new data is stopped.
    """
    storage = storage_status(user, db)
    limit = storage["limit_bytes"]
    if limit is None:
        return
    if storage["used_bytes"] - replacing_bytes + new_bytes > limit:
        raise HTTPException(
            status_code=403,
            detail=(
                f"Lagringsplassen for vedlegg er full ({limit // (1024 * 1024 * 1024)} GB). "
                "Vedleggene dine er fortsatt tilgjengelige. Du kan kjøpe 10 GB ekstra "
                "for 20 kr/år, se Abonnement i innstillingene."
            )
        )


def increment_monthly_usage(user: User, db: Session):
    """Increment user's monthly upload count"""
    now = datetime.utcnow()

    usage = db.query(UserMonthlyUsage).filter(
        UserMonthlyUsage.user_id == user.id,
        UserMonthlyUsage.year == now.year,
        UserMonthlyUsage.month == now.month
    ).first()

    if usage:
        usage.upload_count += 1
    else:
        usage = UserMonthlyUsage(
            user_id=user.id,
            year=now.year,
            month=now.month,
            upload_count=1
        )
        db.add(usage)

    db.commit()


def increment_ai_usage(user: User, db: Session):
    now = datetime.utcnow()
    usage = db.query(UserMonthlyUsage).filter(
        UserMonthlyUsage.user_id == user.id,
        UserMonthlyUsage.year == now.year,
        UserMonthlyUsage.month == now.month
    ).first()

    if usage:
        usage.ai_operations_count = (usage.ai_operations_count or 0) + 1
    else:
        usage = UserMonthlyUsage(
            user_id=user.id,
            year=now.year,
            month=now.month,
            upload_count=0,
            ai_operations_count=1
        )
        db.add(usage)
    db.commit()


@router.post("/upload", response_model=ReceiptSchema)
async def upload_receipt(
    file: UploadFile = File(...),
    attachment_type: str = Form("RECEIPT"),
    receipt_date: Optional[date] = Form(None),
    due_date: Optional[date] = Form(None),
    amount: Optional[Decimal] = Form(None),
    description: Optional[str] = Form(None),
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_active_user),
    current_ledger: Ledger = Depends(get_current_ledger)
):
    """Upload a receipt or invoice"""
    check_subscription_limits(current_user, current_ledger, db)

    try:
        att_type = AttachmentType(attachment_type.upper())
    except ValueError:
        raise HTTPException(status_code=400, detail="Ugyldig vedleggstype. Bruk RECEIPT eller INVOICE.")

    file_ext = Path(file.filename).suffix.lower()
    if file_ext not in ALLOWED_EXTENSIONS:
        raise HTTPException(
            status_code=400,
            detail=f"File type not allowed. Allowed types: {', '.join(ALLOWED_EXTENSIONS)}"
        )

    contents = await file.read()
    file_size = len(contents)

    if file_size > MAX_FILE_SIZE:
        raise HTTPException(
            status_code=400,
            detail=f"File too large. Maximum size: {MAX_FILE_SIZE / 1024 / 1024}MB"
        )

    # Compress images before storing — keeps DB lean and stays within Anthropic limits
    content_type = file.content_type or ''
    if content_type.startswith('image/') and content_type != 'image/heic':
        contents, content_type = compress_image(contents, content_type)
        file_size = len(contents)

    check_storage(current_user, db, file_size)

    receipt = Receipt(
        ledger_id=current_ledger.id,
        uploaded_by=current_user.id,
        file_data=contents,
        original_filename=file.filename,
        file_size=file_size,
        mime_type=content_type,
        attachment_type=att_type,
        receipt_date=receipt_date,
        due_date=due_date,
        amount=amount,
        description=description,
        status=ReceiptStatus.PENDING
    )

    db.add(receipt)
    db.commit()
    db.refresh(receipt)

    sync_planned_from_receipt(db, receipt, created_by=current_user.id)
    db.commit()

    increment_monthly_usage(current_user, db)

    return receipt


@router.get("/", response_model=List[ReceiptSchema])
def get_receipts(
    status: Optional[str] = None,
    q: Optional[str] = None,
    transaction_id: Optional[int] = None,
    skip: int = 0,
    limit: int = 100,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_active_user),
    current_ledger: Ledger = Depends(get_current_ledger)
):
    """Get all receipts in queue, with optional text search and transaction filter"""
    query = db.query(Receipt).filter(Receipt.ledger_id == current_ledger.id)

    if transaction_id is not None:
        query = query.filter(Receipt.matched_transaction_id == transaction_id)

    if status:
        try:
            receipt_status = ReceiptStatus(status)
            query = query.filter(Receipt.status == receipt_status)
        except ValueError:
            raise HTTPException(status_code=400, detail="Invalid status value")

    if q:
        like = f"%{q}%"
        from sqlalchemy import or_
        query = query.filter(or_(
            Receipt.original_filename.ilike(like),
            Receipt.description.ilike(like),
            Receipt.ai_extracted_vendor.ilike(like),
            Receipt.ai_extracted_description.ilike(like),
        ))

    receipts = query.order_by(Receipt.created_at.desc()).offset(skip).limit(limit).all()
    return receipts


@router.get("/{receipt_id}", response_model=ReceiptSchema)
def get_receipt(
    receipt_id: int,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_active_user),
    current_ledger: Ledger = Depends(get_current_ledger)
):
    """Get a specific receipt"""
    receipt = db.query(Receipt).filter(
        Receipt.id == receipt_id,
        Receipt.ledger_id == current_ledger.id
    ).first()

    if not receipt:
        raise HTTPException(status_code=404, detail="Receipt not found")

    return receipt


@router.get("/{receipt_id}/suggest-match")
def suggest_match(
    receipt_id: int,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_active_user),
    current_ledger: Ledger = Depends(get_current_ledger)
):
    """Return scored transaction suggestions for matching a receipt.

    Scores by:
    - Amount proximity (0–60 pts)
    - Vendor name found in transaction description (30 pts)
    - Date proximity (3–10 pts):
      - Receipts: within purchase_date..purchase_date+3
      - Invoices (due_date set): within receipt_date..due_date+3, scored by proximity to due_date
    """
    receipt = db.query(Receipt).filter(
        Receipt.id == receipt_id,
        Receipt.ledger_id == current_ledger.id
    ).first()
    if not receipt:
        raise HTTPException(status_code=404, detail="Receipt not found")

    purchase_date = receipt.receipt_date or receipt.ai_extracted_date
    due_date = receipt.due_date
    amount = receipt.amount or receipt.ai_extracted_amount
    vendor = (receipt.ai_extracted_vendor or "").lower().strip()
    is_invoice = due_date is not None

    if not purchase_date:
        return []

    # A credit note (negative amount) is paid out "at maturity", often without a
    # stated due date, so the refund can land weeks after the invoice date
    is_credit = amount is not None and amount < 0

    if is_invoice:
        date_from = purchase_date
        date_to = due_date + timedelta(days=3)
    elif is_credit:
        date_from = purchase_date
        date_to = purchase_date + timedelta(days=CREDIT_NOTE_WINDOW_DAYS)
    else:
        date_from = purchase_date
        date_to = purchase_date + timedelta(days=3)

    from sqlalchemy.orm import joinedload
    transactions = (
        db.query(Transaction)
        .options(joinedload(Transaction.journal_entries))
        .filter(
            Transaction.ledger_id == current_ledger.id,
            Transaction.transaction_date >= date_from,
            Transaction.transaction_date <= date_to,
        )
        .all()
    )

    results = []
    for tx in transactions:
        score = 0
        reasons = []

        # Amount scoring
        if amount:
            total_debit = sum(float(e.debit or 0) for e in tx.journal_entries)
            total_credit = sum(float(e.credit or 0) for e in tx.journal_entries)
            tx_amount = max(total_debit, total_credit)
            # Journal totals are unsigned; a credit note's refund is just as
            # large as its (negative) amount, so compare magnitudes
            target = abs(float(amount))
            if tx_amount > 0 and target > 0:
                diff = abs(tx_amount - target)
                rel = diff / target
                if diff < 0.01:
                    score += 60
                    reasons.append("Eksakt beløp")
                elif rel < 0.02:
                    score += 40
                    reasons.append("Nær beløp (< 2 %)")
                elif rel < 0.10:
                    score += 20
                    reasons.append("Omtrentlig beløp (< 10 %)")

        # Vendor match
        if vendor and tx.description:
            desc = tx.description.lower()
            if vendor in desc or any(w in desc for w in vendor.split() if len(w) > 3):
                score += 30
                reasons.append("Leverandørnavn")

        # Date proximity — for invoices score relative to due_date, else purchase_date
        anchor = due_date if is_invoice else purchase_date
        days_diff = abs((tx.transaction_date - anchor).days)
        if is_credit and not is_invoice:
            # Refund date is unknown, so the date says nothing; only amount and
            # payee may put a transaction from the 30-day window on the list
            date_score = 0
        else:
            date_score = max(0, 10 - days_diff * 2)   # 10 / 8 / 6 / 4 for day 0/1/2/3
        score += date_score

        if score > 0:
            results.append({
                "transaction": TransactionSchema.model_validate(tx),
                "score": score,
                "reasons": reasons,
            })

    results.sort(key=lambda x: x["score"], reverse=True)
    return results


@router.get("/{receipt_id}/image")
def get_receipt_image(
    receipt_id: int,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_user_from_query_token),
    current_ledger: Ledger = Depends(get_ledger_from_query)
):
    """Get the receipt image file (auth via query params for <img> tags)"""
    receipt = db.query(Receipt).filter(
        Receipt.id == receipt_id,
        Receipt.ledger_id == current_ledger.id
    ).first()

    if not receipt:
        raise HTTPException(status_code=404, detail="Receipt not found")

    if not receipt.file_data:
        raise HTTPException(status_code=404, detail="Image data not found")

    return Response(
        content=receipt.file_data,
        media_type=receipt.mime_type or "application/octet-stream",
        headers={"Cache-Control": "private, max-age=3600"}
    )


@router.post("/{receipt_id}/match/{transaction_id}")
def match_receipt_to_transaction(
    receipt_id: int,
    transaction_id: int,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_active_user),
    current_ledger: Ledger = Depends(get_current_ledger)
):
    """Match a receipt to a transaction"""
    receipt = db.query(Receipt).filter(
        Receipt.id == receipt_id,
        Receipt.ledger_id == current_ledger.id
    ).first()

    if not receipt:
        raise HTTPException(status_code=404, detail="Receipt not found")

    transaction = db.query(Transaction).filter(
        Transaction.id == transaction_id,
        Transaction.ledger_id == current_ledger.id
    ).first()

    if not transaction:
        raise HTTPException(status_code=404, detail="Transaction not found")

    receipt.matched_transaction_id = transaction_id
    receipt.status = ReceiptStatus.MATCHED
    receipt.matched_at = datetime.now()
    receipt.matched_by = current_user.id

    planned = db.query(PlannedTransaction).filter(
        PlannedTransaction.receipt_id == receipt.id,
        PlannedTransaction.status == PlannedTransactionStatus.OPEN
    ).first()
    if planned:
        mark_planned_matched(db, planned, transaction, matched_by=current_user.id)

    db.commit()
    db.refresh(receipt)

    return {
        "message": "Receipt matched to transaction",
        "receipt_id": receipt_id,
        "transaction_id": transaction_id
    }


@router.post("/{receipt_id}/unmatch")
def unmatch_receipt(
    receipt_id: int,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_active_user),
    current_ledger: Ledger = Depends(get_current_ledger)
):
    """Remove match from receipt"""
    receipt = db.query(Receipt).filter(
        Receipt.id == receipt_id,
        Receipt.ledger_id == current_ledger.id
    ).first()

    if not receipt:
        raise HTTPException(status_code=404, detail="Receipt not found")

    receipt.matched_transaction_id = None
    receipt.status = ReceiptStatus.PENDING
    receipt.matched_at = None
    receipt.matched_by = None

    reopen_planned_for_receipt(db, receipt.id)

    db.commit()
    db.refresh(receipt)

    return {"message": "Receipt unmatched"}


@router.delete("/{receipt_id}")
def delete_receipt(
    receipt_id: int,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_active_user),
    current_ledger: Ledger = Depends(get_current_ledger)
):
    """Delete a receipt"""
    receipt = db.query(Receipt).filter(
        Receipt.id == receipt_id,
        Receipt.ledger_id == current_ledger.id
    ).first()

    if not receipt:
        raise HTTPException(status_code=404, detail="Receipt not found")

    db.query(PlannedTransaction).filter(
        PlannedTransaction.receipt_id == receipt.id
    ).delete()
    db.delete(receipt)
    db.commit()

    return {"message": "Receipt deleted"}


@router.put("/{receipt_id}", response_model=ReceiptSchema)
def update_receipt(
    receipt_id: int,
    receipt_update: ReceiptCreate,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_active_user),
    current_ledger: Ledger = Depends(get_current_ledger)
):
    """Update receipt metadata"""
    receipt = db.query(Receipt).filter(
        Receipt.id == receipt_id,
        Receipt.ledger_id == current_ledger.id
    ).first()

    if not receipt:
        raise HTTPException(status_code=404, detail="Receipt not found")

    try:
        receipt.attachment_type = AttachmentType(receipt_update.attachment_type.upper())
    except ValueError:
        pass

    receipt.receipt_date = receipt_update.receipt_date
    receipt.due_date = receipt_update.due_date
    receipt.amount = receipt_update.amount
    receipt.description = receipt_update.description
    # Older clients do not know these fields; leaving them out keeps them
    fields = receipt_update.model_fields_set
    if "payee_account" in fields:
        receipt.payee_account = digits_only(receipt_update.payee_account)
    if "kid" in fields:
        receipt.kid = digits_only(receipt_update.kid)

    sync_planned_from_receipt(db, receipt, created_by=current_user.id)

    db.commit()
    db.refresh(receipt)

    return receipt


SUPPORTED_IMAGE_TYPES = {
    "image/jpeg", "image/jpg", "image/png", "image/gif", "image/webp",
}


# Account types the model may post to, in the order they are offered. Expenses
# come first because an ordinary purchase belongs on a cost account; the balance
# accounts exist for the few attachments that are not a cost at all.
CHART_TYPES = (
    (AccountType.EXPENSE, "Kostnadskontoer"),
    (AccountType.ASSET, "Eiendelskontoer"),
    (AccountType.LIABILITY, "Gjeldskontoer"),
)
# An account note is a hint, not an essay; a runaway description would crowd
# out the rest of the chart
MAX_ACCOUNT_NOTE = 300


def account_chart(db: Session, ledger_id: int) -> str:
    """The ledger's own accounts, one per line, with the user's own notes.

    The model must pick from this chart; a number from the generic Norwegian
    standard chart never matches and is discarded.

    An account's description is the user's own rule for when to use it, and it
    carries knowledge the name cannot: "Utlegg som dekkes av loyvehaver" tells
    the model what belongs there in a way "Utlegg taxi" never will. It is
    passed along verbatim, per ledger, so each household teaches the model its
    own habits.

    Balance accounts are included because some attachments are not an expense:
    a credit card statement settles purchases already booked one by one, a loan
    notice pays down debt, an invoice for a new window is capitalised. Without
    them the model has nowhere to put those and answers null.
    """
    # The account the money leaves is booked by the bank side, never by the
    # attachment, so offering it only invites a nonsense suggestion. A credit
    # card is the exception: a card statement is paid from the bank account to
    # the card, so the card itself is the counter-account.
    payment_accounts = {
        account_id for (account_id,) in db.query(BankAccount.account_id).filter(
            BankAccount.ledger_id == ledger_id,
            BankAccount.account_id.isnot(None),
            BankAccount.account_type != BankAccountType.CREDIT_CARD,
        )
    }

    accounts = db.query(Account).filter(
        Account.ledger_id == ledger_id,
        Account.account_type.in_([t for t, _ in CHART_TYPES]),
        Account.is_active == True  # noqa: E712
    ).order_by(Account.account_number).all()

    by_type: dict = {t: [] for t, _ in CHART_TYPES}
    for a in accounts:
        if a.id in payment_accounts:
            continue
        line = f"{a.account_number} {a.account_name}"
        note = " ".join((a.description or "").split())[:MAX_ACCOUNT_NOTE]
        if note:
            line += f" -- {note}"
        by_type[a.account_type].append(line)

    blocks = [
        f"{label}:\n" + "\n".join(by_type[account_type])
        for account_type, label in CHART_TYPES if by_type[account_type]
    ]
    return "\n\n".join(blocks)


def _extraction_prompt(accounts_text: str) -> str:
    return (
        "Analyser dette vedlegget og ekstraher følgende informasjon som JSON:\n"
        "- vendor: leverandørens navn (string eller null)\n"
        "- description: kort oppsummering av hva som faktisk er kjøpt, lest av\n"
        "  varelinjene. Nevn de viktigste varene, gjerne med antall, adskilt med\n"
        "  komma — for eksempel «Maling 10 l, pensler, maskeringsteip». Gjelder\n"
        "  fakturaen en tjeneste eller et abonnement, beskriv perioden eller\n"
        "  leveransen i stedet, for eksempel «Strøm september 2026, 412 kWh».\n"
        "  Maks 200 tegn. Gjenta ikke leverandørnavnet (string eller null)\n"
        "- date: dato for kvittering/faktura i ISO-format YYYY-MM-DD (string eller null)\n"
        "- amount: beløpet kunden faktisk skal betale, inkludert mva og etter at alle\n"
        "  fradrag er trukket fra. Les det ferdige sluttbeløpet som står på vedlegget —\n"
        "  summer aldri delsummer selv. Beløpet står ofte merket «Å betale»,\n"
        "  «Beløp å betale», «Sum å betale», «Total», eller «Trekkes fra konto» ved\n"
        "  AvtaleGiro. Negative linjer (strømstøtte, Norgespris, rabatt, tilgodebeløp,\n"
        "  kreditnota, fradrag fra netteier) reduserer beløpet og skal være hensyntatt.\n"
        "  Hvis flere totaler finnes, velg den som er kundens faktiske betaling — den er\n"
        "  aldri større enn summen av delsummene. Tall uten valutasymbol (number eller null)\n"
        "- due_date: forfallsdato i ISO-format YYYY-MM-DD, kun hvis dette er en faktura (string eller null)\n"
        "- is_invoice: true hvis dette er en faktura, false hvis kvittering (boolean)\n"
        "- payee_account: kontonummeret fakturaen skal betales til, 11 sifre, kun\n"
        "  sifre uten punktum eller mellomrom. Står ofte merket «Til konto»,\n"
        "  «Kontonummer» eller «Betales til». Kun for fakturaer; ved AvtaleGiro,\n"
        "  eFaktura uten kontonummer eller kvittering: null (string eller null)\n"
        "- kid: KID-nummeret, kun sifre (kan ende på -). Står merket «KID» eller\n"
        "  «Kundeidentifikasjon». Bruk aldri fakturanummer, kundenummer eller\n"
        "  ordrenummer som KID; finnes ingen KID, svar null (string eller null)\n"
        "- suggested_account: kontonummeret som passer best fra kontoplanen nedenfor.\n"
        "  Bruk kun et nummer som står i listen; finner du ingen som passer, svar null.\n"
        "  Et vanlig kjøp hører på en kostnadskonto. Balansekontoene er for de få\n"
        "  vedleggene som ikke er en kostnad: en kredittkortfaktura, der kjøpene\n"
        "  alt er kostnadsført hver for seg da de ble gjort, et terminvarsel på et\n"
        "  lån, eller en faktura for noe som øker verdien av en eiendel. Er du i\n"
        "  tvil mellom en kostnadskonto og en balansekonto, velg kostnadskontoen\n"
        "  (string eller null)\n"
        "- confidence: din sikkerhetsscore for ekstraksjonen, 0.0 til 1.0 (number)\n"
        "\nKontoplanen i dette regnskapet. Teksten etter -- er brukerens egen regel\n"
        "for når kontoen skal brukes, og veier tyngre enn kontonavnet:\n"
        f"{accounts_text}\n"
        "\nSvar kun med JSON, ingen forklaringstekst."
    )


def _response_text(message) -> str:
    """The model's text, whichever blocks it chose to emit.

    A response may open with a thinking block, in which case content[0] has no
    .text at all. Only the text blocks carry the answer; everything else is
    reasoning we did not ask for and do not store.
    """
    parts = [
        block.text for block in message.content
        if getattr(block, "type", None) == "text" and getattr(block, "text", None)
    ]
    if not parts:
        raise ValueError("AI-svaret inneholdt ingen tekst.")
    return "\n".join(parts).strip()


def interpret_attachment(client, file_bytes: bytes, mime: str, accounts_text: str) -> dict:
    """Read one attachment and return the extracted fields.

    Shared by the button and by any backfill, so the two can never read the
    same receipt by different rules.
    """
    file_data = base64.standard_b64encode(file_bytes).decode("utf-8")
    source = {"type": "base64", "media_type": mime, "data": file_data}
    content_block = (
        {"type": "document", "source": source}
        if mime == "application/pdf"
        else {"type": "image", "source": source}
    )

    message = client.messages.create(
        model="claude-sonnet-5",
        max_tokens=1024,
        messages=[{
            "role": "user",
            "content": [content_block, {"type": "text", "text": _extraction_prompt(accounts_text)}],
        }]
    )

    raw = _response_text(message)
    # Strip markdown code fences if present (```json ... ``` or ``` ... ```)
    if raw.startswith("```"):
        raw = raw.split("```", 2)[1]
        if raw.startswith("json"):
            raw = raw[4:]
        raw = raw.rsplit("```", 1)[0].strip()
    return json.loads(raw)


@router.post("/{receipt_id}/extract", response_model=ReceiptSchema)
async def extract_receipt_ai(
    receipt_id: int,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_active_user),
    current_ledger: Ledger = Depends(get_current_ledger),
    settings=Depends(get_settings)
):
    """Extract metadata from a receipt/invoice using AI.

    Runs on the user's own Anthropic key when they have set one, otherwise on
    the platform key for Premium subscribers.
    """
    api_key = resolve_ai_api_key(current_user, db, settings.anthropic_api_key)

    receipt = db.query(Receipt).filter(
        Receipt.id == receipt_id,
        Receipt.ledger_id == current_ledger.id
    ).options(undefer(Receipt.file_data)).first()

    if not receipt:
        raise HTTPException(status_code=404, detail="Receipt not found")

    if not receipt.file_data:
        raise HTTPException(status_code=400, detail="Ingen bildefil funnet.")

    mime = (receipt.mime_type or "").lower()
    if mime not in SUPPORTED_IMAGE_TYPES and mime != "application/pdf":
        raise HTTPException(
            status_code=400,
            detail="AI-gjenkjenning støttes for bilder (JPEG, PNG, WebP) og PDF-filer."
        )

    try:
        import anthropic
        client = anthropic.Anthropic(api_key=api_key)
        # The SDK call blocks; off the event loop it no longer stalls every other request
        result = await run_in_threadpool(
            interpret_attachment,
            client, receipt.file_data, mime, account_chart(db, current_ledger.id)
        )

        receipt.ai_extracted_vendor = result.get("vendor")
        # What was bought, so a purchase can be found again by what it was and
        # not only by who sold it. Falls back to the vendor when the attachment
        # carries no readable line items.
        receipt.ai_extracted_description = (
            result.get("description") or result.get("vendor")
        )
        # The model only sees this one attachment. When it cannot place the
        # account, the ledger's own history often can: the same counterparty
        # has been posted somewhere before, 24 months back, and the most used
        # account is a better guess than nothing. The model's own answer is
        # never overridden -- it has read the chart, including the notes the
        # user wrote on each account.
        suggested = result.get("suggested_account")
        if not suggested and result.get("vendor"):
            history = suggestions_for_vendor(db, current_ledger.id, result["vendor"])
            if history:
                suggested = history[0]["account_number"]
        receipt.ai_suggested_account = suggested
        receipt.ai_confidence = result.get("confidence")
        receipt.ai_processed_at = datetime.utcnow()
        receipt.ai_processing_error = None

        if result.get("amount") is not None:
            receipt.ai_extracted_amount = Decimal(str(result["amount"]))
            if not receipt.amount:
                receipt.amount = receipt.ai_extracted_amount

        if result.get("date"):
            try:
                receipt.ai_extracted_date = date.fromisoformat(result["date"])
                if not receipt.receipt_date:
                    receipt.receipt_date = receipt.ai_extracted_date
            except ValueError:
                pass

        if result.get("due_date"):
            try:
                extracted_due = date.fromisoformat(result["due_date"])
                if not receipt.due_date:
                    receipt.due_date = extracted_due
            except ValueError:
                pass

        if result.get("is_invoice"):
            receipt.attachment_type = AttachmentType.INVOICE

        # Kept even when the check digit fails: the user sees the warning and
        # can correct one digit, which beats retyping the whole number
        if not receipt.payee_account:
            receipt.payee_account = digits_only(result.get("payee_account"))
        if not receipt.kid:
            receipt.kid = digits_only(result.get("kid"))

        sync_planned_from_receipt(db, receipt, created_by=current_user.id)

        db.commit()
        db.refresh(receipt)
        increment_ai_usage(current_user, db)

        return receipt

    except json.JSONDecodeError:
        receipt.ai_processing_error = "Kunne ikke tolke AI-svar som JSON"
        db.commit()
        raise HTTPException(status_code=500, detail="AI returnerte ugyldig data. Prøv igjen.")
    except Exception as e:
        receipt.ai_processing_error = str(e)
        db.commit()
        raise HTTPException(status_code=500, detail=f"AI-gjenkjenning feilet: {str(e)}")


@router.post("/{receipt_id}/rotate")
async def rotate_receipt(
    receipt_id: int,
    file: UploadFile = File(...),
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_active_user),
    current_ledger: Ledger = Depends(get_current_ledger)
):
    """Replace receipt image with rotated version"""
    receipt = db.query(Receipt).filter(
        Receipt.id == receipt_id,
        Receipt.ledger_id == current_ledger.id
    ).first()

    if not receipt:
        raise HTTPException(status_code=404, detail="Receipt not found")

    contents = await file.read()
    file_size = len(contents)

    if file_size > MAX_FILE_SIZE:
        raise HTTPException(
            status_code=400,
            detail=f"File too large. Maximum size: {MAX_FILE_SIZE / 1024 / 1024}MB"
        )

    content_type = file.content_type or 'image/jpeg'
    if content_type.startswith('image/') and content_type != 'image/heic':
        contents, content_type = compress_image(contents, content_type)
        file_size = len(contents)

    if receipt.uploaded_by == current_user.id:
        check_storage(current_user, db, file_size, replacing_bytes=receipt.file_size or 0)

    receipt.file_data = contents
    receipt.file_size = file_size
    receipt.mime_type = content_type

    db.commit()

    return {"message": "Receipt rotated successfully"}
