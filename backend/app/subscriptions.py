"""Subscription tier checks shared across routes."""
from datetime import datetime
from typing import Optional

from fastapi import HTTPException
from sqlalchemy import func, or_
from sqlalchemy.orm import Session

from .bank_integration.encryption import TokenEncryption
from .models import Receipt, SubscriptionStatus, SubscriptionTier, User, UserSubscription

MB = 1024 * 1024
# Share of the storage limit at which the user is warned
STORAGE_WARN_SHARE = 0.8


def active_subscription(user: User, db: Session) -> Optional[UserSubscription]:
    """The user's subscription in force right now, if any.

    A subscription with an expiry date (a trial month, a paid period) stops
    counting the moment it runs out; nothing has to flip its status.
    """
    return db.query(UserSubscription).filter(
        UserSubscription.user_id == user.id,
        UserSubscription.status == SubscriptionStatus.ACTIVE,
        or_(UserSubscription.expires_at.is_(None),
            UserSubscription.expires_at > datetime.utcnow()),
    ).first()


def active_tier(user: User, db: Session) -> SubscriptionTier:
    """The user's active tier. No active subscription means FREE."""
    subscription = active_subscription(user, db)
    return subscription.plan.tier if subscription else SubscriptionTier.FREE


def storage_status(user: User, db: Session) -> dict:
    """Attachment storage used by the user against what their plan allows.

    Counted per uploader, so in a shared ledger each member's own uploads count
    against their own plan. limit_bytes is None when there is no cap.
    """
    used = db.query(func.coalesce(func.sum(Receipt.file_size), 0)).filter(
        Receipt.uploaded_by == user.id
    ).scalar() or 0

    subscription = active_subscription(user, db)
    limit = None
    if subscription and subscription.plan.max_storage_mb is not None:
        limit = (subscription.plan.max_storage_mb + (subscription.extra_storage_mb or 0)) * MB

    return {
        "used_bytes": int(used),
        "limit_bytes": limit,
        "warning": limit is not None and used >= limit * STORAGE_WARN_SHARE,
        "full": limit is not None and used >= limit,
    }


def require_bank_integration(user: User, db: Session) -> None:
    """Connecting a bank through Enable Banking is closed to users.

    The Enable Banking application runs in development mode, which is free but
    only reaches the owner's own accounts; production pricing is out of reach.
    Administrators keep access. Everyone else has SpareBank 1 sync from the
    Android app, CSV import and AI import.

    Only the endpoints that start or re-enable a connection are gated —
    syncing and reading existing connections stay open so nothing that is
    already flowing breaks.
    """
    if not user.is_admin:
        raise HTTPException(
            status_code=403,
            detail=(
                "Automatisk banksynk er bare tilgjengelig for SpareBank 1, fra "
                "Android-appen. For andre banker kan du importere fra CSV-fil, "
                "eller med AI fra skjermbilde eller innlimt tekst."
            )
        )


def personal_ai_key(user: User) -> Optional[str]:
    """The user's own Anthropic key, or None if they haven't set one."""
    if not user.ai_api_key_encrypted:
        return None
    try:
        return TokenEncryption().decrypt(user.ai_api_key_encrypted)
    except Exception:
        # A key encrypted under a rotated SECRET_KEY is unusable; treat as unset
        return None


def resolve_ai_api_key(user: User, db: Session, platform_key: Optional[str]) -> str:
    """Which Anthropic key AI features should run on.

    A personal key always wins: it costs the platform nothing, so it unlocks AI
    on any tier. Without one, AI is a Premium feature on the platform key.
    """
    own = personal_ai_key(user)
    if own:
        return own

    if active_tier(user, db) != SubscriptionTier.PREMIUM:
        raise HTTPException(
            status_code=403,
            detail=(
                "AI-gjenkjenning krever Premium-abonnement, eller at du legger inn "
                "din egen API-nøkkel under innstillinger."
            )
        )

    if not platform_key:
        raise HTTPException(status_code=503, detail="AI-gjenkjenning er ikke konfigurert.")
    return platform_key
