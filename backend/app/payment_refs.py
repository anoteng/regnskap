"""Norwegian payment details on an invoice: the payee's account number and KID.

Both carry a check digit, so a misread digit - by the AI or by a tired eye -
is caught before it reaches the bank instead of after. The bank would reject
an invalid KID anyway, but an account number that happens to be valid for
someone else would not be, which is why the account check matters most.
"""
import re
from typing import Optional

ACCOUNT_LENGTH = 11
KID_MIN_LENGTH = 2
KID_MAX_LENGTH = 25

# Weights for the account number's first ten digits, left to right
_ACCOUNT_WEIGHTS = (5, 4, 3, 2, 7, 6, 5, 4, 3, 2)


def digits_only(value: Optional[str]) -> Optional[str]:
    """Spaces, dots and dashes as printed on the invoice, removed; None if empty.

    A KID may end in '-' when its MOD11 check digit is 10, so a trailing dash
    is kept.
    """
    if value is None:
        return None
    text = str(value).strip()
    trailing_dash = text.endswith("-")
    cleaned = re.sub(r"\D", "", text)
    if not cleaned:
        return None
    return cleaned + "-" if trailing_dash else cleaned


def account_is_valid(account: Optional[str]) -> bool:
    """MOD11 on an 11-digit Norwegian account number."""
    if not account or len(account) != ACCOUNT_LENGTH or not account.isdigit():
        return False
    total = sum(int(d) * w for d, w in zip(account[:10], _ACCOUNT_WEIGHTS))
    check = 11 - total % 11
    if check == 11:
        check = 0
    if check == 10:
        return False
    return check == int(account[10])


def _mod10_ok(kid: str) -> bool:
    total = 0
    for i, ch in enumerate(reversed(kid)):
        d = int(ch)
        if i % 2 == 1:
            d *= 2
            if d > 9:
                d -= 9
        total += d
    return total % 10 == 0


def _mod11_ok(kid: str) -> bool:
    body, check_char = kid[:-1], kid[-1]
    total = sum(int(d) * (2 + i % 6) for i, d in enumerate(reversed(body)))
    check = 11 - total % 11
    if check == 11:
        check = 0
    if check == 10:
        return check_char == "-"
    return check_char.isdigit() and check == int(check_char)


def kid_is_valid(kid: Optional[str]) -> bool:
    """A KID is valid under MOD10 or MOD11; the payee chooses which."""
    if not kid or not KID_MIN_LENGTH <= len(kid) <= KID_MAX_LENGTH:
        return False
    if not kid[:-1].isdigit():
        return False
    if kid.endswith("-"):
        return _mod11_ok(kid)
    return kid.isdigit() and (_mod10_ok(kid) or _mod11_ok(kid))
