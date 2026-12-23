"""Investment values read by AI from a broker's screenshot.

Kron and Nordnet show every account with its current value on one screen.
Keying those figures in by hand, one market value adjustment per account, is
the chore this saves. Two steps, as with the AI import of transactions:

1. preview: the model reads the accounts and values; the server suggests the
   ledger account each belongs to. Nothing is stored.
2. commit: the rows the user kept become market value adjustments, through
   the same set_market_value the web page uses, and the links are remembered.

The model reads; the server links. Which account "Nora" on Nordnet is cannot
be read off a screenshot, but the ledger knows - from a link the user made
before, or from the account names.
"""
import json
import re
from datetime import date
from decimal import Decimal, InvalidOperation
from typing import List, Optional

from starlette.concurrency import run_in_threadpool
from fastapi import APIRouter, Depends, File, HTTPException, UploadFile
from pydantic import BaseModel, Field
from sqlalchemy import func
from sqlalchemy.orm import Session

from backend.config import get_settings
from backend.database import get_db
from ..auth import get_current_active_user, require_ledger_write
from ..market_value import balance_at, set_market_value
from ..models import Account, AccountType, BankAccount, Ledger, MarketValueMapping, Transaction, User
from ..subscriptions import resolve_ai_api_key
from .ai_import import MAX_IMAGE_BYTES, _image_blocks, _parse
from .receipts import SUPPORTED_IMAGE_TYPES, _response_text, increment_ai_usage

router = APIRouter(prefix="/market-values", tags=["market-values"])

MAX_IMAGES = 6

# Words that say what kind of account it is, or where, but not which one.
# Matching on these alone would link every ASK at Kron to the first one found.
_GENERIC = {
    "ask", "ips", "epk", "pkb", "konto", "for", "og", "med", "kron", "nordnet",
    "dnb", "klp", "sbanken", "storebrand", "spare", "sparing", "fond", "fondskonto",
    "aksjer", "aksjesparekonto", "investeringskonto", "pensjon", "pensjonskonto",
    "individuell", "pensjonssparing", "egen", "bank", "sparebank", "sparekonto",
}
# Types of which a person rarely has more than one: enough to link on alone
_SINGULAR_TYPES = {"ips", "epk", "pkb"}
# The long names brokers print, folded into the short ones ledgers use
_SYNONYMS = (
    (r"aksjesparekonto", "ask"),
    (r"individuell\s+pensjonssparing", "ips pensjonssparing"),
    (r"egen\s+pensjonskonto", "epk"),
    (r"pensjonskapitalbevis", "pensjonskapitalbevis pkb"),
)


def _words(*texts: Optional[str]) -> set:
    joined = " ".join(t for t in texts if t).lower()
    words = set(re.findall(r"[a-zæøå0-9]{2,}", joined))
    for pattern, short in _SYNONYMS:
        if re.search(pattern, joined):
            words |= set(short.split())
    return words


def _key(text: Optional[str]) -> str:
    return " ".join((text or "").lower().split())[:200]


def _prompt() -> str:
    today = date.today().isoformat()
    return f"""The user has given you screenshots from an investment app or online broker, \
such as Kron or Nordnet, showing their accounts and what each is worth. Read every account.

Today is {today}.

For each account give:
- "provider": the company whose app this is (for example "Kron", "Nordnet"), from the logo, \
layout or text; the same for every account on one screenshot
- "name": the account's own name as shown ("Fire", "Lekepenger", "Aksjesparekonto Amund", \
"Konto for pensjonskapitalbevis")
- "type": the kind of account, when shown or evident: "ASK", "IPS", "PKB" \
(pensjonskapitalbevis), "EPK", "SPAREKONTO", "FOND" or null. On Kron the grey line under \
the name is the type ("Aksjesparekonto" means ASK).
- "value": the account's current total value in NOK, as a number

The value is the account's balance. Never use the change shown beside or below it: a \
return in kroner or percent ("+32 kr", "-0,49%", "+2 409 kr"), coloured green or red, is \
not the value. Skip the grand total for all accounts, headings, offers and anything that \
is not an account. Give accounts showing 0 kr too.

A tall screenshot may reach you as consecutive slices with a small overlap, and two \
screenshots of one app may overlap while scrolling. An account seen twice that way is one \
account: give it once. In notes, speak of the apps by name, never of image numbers, and \
only when something is unclear.

Answer with JSON only: {{"accounts": [ ... ], "as_of": "YYYY-MM-DD if the screenshot \
states a date for the values, else null", "notes": "anything the user should know, in \
Norwegian, or null"}}"""


def _clean(found: list) -> List[dict]:
    rows = []
    for item in found or []:
        try:
            value = Decimal(str(item["value"]).replace(" ", "").replace(",", ".")).quantize(Decimal("0.01"))
        except (KeyError, InvalidOperation, ValueError):
            continue
        name = str(item.get("name") or "").strip()[:200]
        if not name:
            continue
        rows.append({
            "provider": str(item.get("provider") or "").strip()[:100],
            "name": name,
            "type": (str(item["type"]).strip().upper()[:20] if item.get("type") else None),
            "value": value,
        })
    return rows


def _candidates(db: Session, ledger_id: int) -> List[Account]:
    """Asset accounts a value can be set on: anything but the bank accounts."""
    bank_ids = {
        account_id for (account_id,) in db.query(BankAccount.account_id).filter(
            BankAccount.ledger_id == ledger_id,
        )
    }
    return [
        a for a in db.query(Account).filter(
            Account.ledger_id == ledger_id,
            Account.account_type == AccountType.ASSET,
            Account.is_active == True,  # noqa: E712
        ).order_by(Account.account_number).all()
        if a.id not in bank_ids
    ]


def _last_valuations(db: Session, accounts: List[Account]) -> dict:
    if not accounts:
        return {}
    out = {}
    for account in accounts:
        last = db.query(func.max(Transaction.transaction_date)).filter(
            Transaction.source_reference.like(f"VR:{account.id}:%")
        ).scalar()
        if last:
            out[account.id] = last
    return out


def _suggest(rows: List[dict], accounts: List[Account], remembered: dict, valued: set) -> None:
    """Pick an account for each row, in place.

    A link the user made before wins. Otherwise the account names decide,
    and only on a word that says which account it is - a name, not "ASK" or
    "Kron". The provider and type then break ties: "Nora" is both a Kron and
    a Nordnet account. Each account is given to one row at most.
    """
    taken = set()
    for row in rows:
        account_id = remembered.get((_key(row["provider"]), _key(row["name"])))
        if account_id and any(a.id == account_id for a in accounts):
            row["account_id"] = account_id
            row["suggestion"] = "remembered"
            taken.add(account_id)
        else:
            row["account_id"] = None
            row["suggestion"] = None

    scored = []
    for i, row in enumerate(rows):
        if row["account_id"]:
            continue
        name_words = _words(row["name"]) - _GENERIC
        context = _words(row["provider"], row["type"], row["name"])
        for account in accounts:
            if account.id in taken:
                continue
            account_words = _words(account.account_name)
            distinctive = name_words & account_words
            if not distinctive:
                continue
            score = 3 * len(distinctive) + len(context & account_words & _GENERIC)
            # An account that already carries market values is the likelier target
            if account.id in valued or account.value_change_account_id:
                score += 1
            scored.append((score, i, account.id))

    for score, i, account_id in sorted(scored, key=lambda s: (-s[0], s[1], s[2])):
        row = rows[i]
        if row["account_id"] or account_id in taken:
            continue
        # A tie between two accounts is a guess, not a suggestion
        rivals = [s for s in scored if s[1] == i and s[0] == score and s[2] not in taken]
        if len(rivals) > 1:
            continue
        row["account_id"] = account_id
        row["suggestion"] = "name"
        taken.add(account_id)

    # "Individuell pensjonssparing" names no one, but most people have one IPS
    for row in rows:
        if row["account_id"]:
            continue
        kinds = _words(row["type"], row["name"]) & _SINGULAR_TYPES
        if not kinds:
            continue
        matches = [a for a in accounts if a.id not in taken and kinds & _words(a.account_name)]
        if len(matches) == 1:
            row["account_id"] = matches[0].id
            row["suggestion"] = "name"
            taken.add(matches[0].id)


def _account_out(account: Account, today: date, last: dict, db: Session) -> dict:
    return {
        "id": account.id,
        "number": account.account_number,
        "name": account.account_name,
        "book_value": str(balance_at(db, account.id, today)),
        "last_valued": last.get(account.id).isoformat() if last.get(account.id) else None,
    }


@router.post("/preview")
async def preview(
    files: List[UploadFile] = File(default=[]),
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_active_user),
    current_ledger: Ledger = Depends(require_ledger_write),
    settings=Depends(get_settings),
):
    """Read accounts and values off broker screenshots. Stores nothing."""
    api_key = resolve_ai_api_key(current_user, db, settings.anthropic_api_key)

    files = [f for f in files if f and f.filename]
    if not files:
        raise HTTPException(status_code=400, detail="Legg ved minst ett skjermbilde.")
    if len(files) > MAX_IMAGES:
        raise HTTPException(status_code=400, detail=f"Maks {MAX_IMAGES} bilder om gangen.")

    images = []
    for upload in files:
        mime = (upload.content_type or "").lower()
        if mime not in SUPPORTED_IMAGE_TYPES:
            raise HTTPException(status_code=400, detail="Skjermbilder må være JPEG, PNG, GIF eller WebP.")
        data = await upload.read()
        if len(data) > MAX_IMAGE_BYTES:
            raise HTTPException(status_code=400, detail="Et av bildene er for stort.")
        try:
            images.extend(_image_blocks(data))
        except Exception:
            raise HTTPException(status_code=400, detail="Kunne ikke lese et av bildene.")

    try:
        import anthropic
        client = anthropic.Anthropic(api_key=api_key)
        # The SDK call blocks; off the event loop it no longer stalls every other request
        message = await run_in_threadpool(
            client.messages.create,
            model="claude-sonnet-5",
            max_tokens=4000,
            messages=[{"role": "user", "content": images + [{"type": "text", "text": _prompt()}]}],
        )
        result = _parse(_response_text(message))
    except json.JSONDecodeError:
        raise HTTPException(status_code=502, detail="AI returnerte ugyldig data. Prøv igjen.")
    except HTTPException:
        raise
    except Exception as e:
        raise HTTPException(status_code=502, detail=f"AI-tolkningen feilet: {e}")

    increment_ai_usage(current_user, db)

    rows = _clean(result.get("accounts"))
    accounts = _candidates(db, current_ledger.id)
    last = _last_valuations(db, accounts)
    remembered = {
        (m.provider, m.external_name): m.account_id
        for m in db.query(MarketValueMapping).filter(MarketValueMapping.ledger_id == current_ledger.id)
    }
    _suggest(rows, accounts, remembered, set(last))

    as_of = None
    if result.get("as_of"):
        try:
            as_of = date.fromisoformat(str(result["as_of"]))
        except ValueError:
            as_of = None
    today = date.today()
    if as_of is None or as_of > today:
        as_of = today

    return {
        "as_of": as_of.isoformat(),
        "notes": result.get("notes"),
        "rows": [{
            "provider": r["provider"],
            "name": r["name"],
            "type": r["type"],
            "value": str(r["value"]),
            "account_id": r["account_id"],
            "suggestion": r["suggestion"],
        } for r in rows],
        "accounts": [_account_out(a, today, last, db) for a in accounts],
    }


class CommitRow(BaseModel):
    account_id: int
    value: Decimal = Field(..., ge=0)
    # What the screenshot called it, so the link is remembered
    provider: str = Field("", max_length=100)
    name: str = Field("", max_length=200)


class CommitRequest(BaseModel):
    as_of: Optional[date] = None
    rows: List[CommitRow] = Field(..., max_length=50)


@router.post("/commit")
def commit(
    request: CommitRequest,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_active_user),
    current_ledger: Ledger = Depends(require_ledger_write),
):
    """Set each kept account to its value, one adjustment each, and remember the links.

    A row that cannot be set - an account with a later valuation, say - is
    reported and the rest go through.
    """
    as_of = request.as_of or date.today()
    if as_of > date.today():
        raise HTTPException(status_code=400, detail="Datoen kan ikke være fram i tid.")
    allowed = {a.id: a for a in _candidates(db, current_ledger.id)}
    if len({r.account_id for r in request.rows}) != len(request.rows):
        raise HTTPException(status_code=400, detail="Samme konto er valgt for flere linjer.")

    results = []
    for row in request.rows:
        account = allowed.get(row.account_id)
        if not account:
            results.append({"account_id": row.account_id, "status": "error",
                            "detail": "Kontoen finnes ikke i regnskapet, eller er en bankkonto."})
            continue
        try:
            with db.begin_nested():
                before = balance_at(db, account.id, as_of)
                transaction = set_market_value(
                    db=db, ledger_id=current_ledger.id, account=account,
                    value=row.value, as_of=as_of, created_by=current_user.id,
                )
                if row.name:
                    key = (_key(row.provider), _key(row.name))
                    mapping = db.query(MarketValueMapping).filter(
                        MarketValueMapping.ledger_id == current_ledger.id,
                        MarketValueMapping.provider == key[0],
                        MarketValueMapping.external_name == key[1],
                    ).first()
                    if mapping:
                        mapping.account_id = account.id
                    else:
                        db.add(MarketValueMapping(
                            ledger_id=current_ledger.id, provider=key[0],
                            external_name=key[1], account_id=account.id,
                        ))
                    db.flush()
            results.append({
                "account_id": account.id,
                "status": "updated" if transaction else "unchanged",
                "change": str(row.value - before),
                "transaction_id": transaction.id if transaction else None,
            })
        except HTTPException as e:
            results.append({"account_id": account.id, "status": "error", "detail": e.detail})

    db.commit()
    return {"as_of": as_of.isoformat(), "results": results}
