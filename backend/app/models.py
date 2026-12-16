from sqlalchemy import Column, Integer, String, Boolean, DateTime, Date, DECIMAL, Text, ForeignKey, Enum as SQLEnum, LargeBinary, UniqueConstraint
from sqlalchemy.orm import relationship, deferred
from sqlalchemy.sql import func
from datetime import datetime
import enum
from backend.database import Base


class AccountType(str, enum.Enum):
    ASSET = "ASSET"
    LIABILITY = "LIABILITY"
    EQUITY = "EQUITY"
    REVENUE = "REVENUE"
    EXPENSE = "EXPENSE"


class BankAccountType(str, enum.Enum):
    CHECKING = "CHECKING"
    SAVINGS = "SAVINGS"
    CREDIT_CARD = "CREDIT_CARD"


class LedgerRole(str, enum.Enum):
    OWNER = "OWNER"
    MEMBER = "MEMBER"
    VIEWER = "VIEWER"


class TransactionStatus(str, enum.Enum):
    DRAFT = "DRAFT"
    POSTED = "POSTED"
    RECONCILED = "RECONCILED"


class ReceiptStatus(str, enum.Enum):
    PENDING = "PENDING"
    MATCHED = "MATCHED"
    ARCHIVED = "ARCHIVED"


class BankConnectionStatus(str, enum.Enum):
    ACTIVE = "ACTIVE"
    EXPIRED = "EXPIRED"
    DISCONNECTED = "DISCONNECTED"
    ERROR = "ERROR"


class BankSyncType(str, enum.Enum):
    MANUAL = "MANUAL"
    AUTO = "AUTO"
    OAUTH_CONNECT = "OAUTH_CONNECT"
    PUSH = "PUSH"


class BankSyncStatus(str, enum.Enum):
    SUCCESS = "SUCCESS"
    PARTIAL = "PARTIAL"
    FAILED = "FAILED"


class BankTransactionImportStatus(str, enum.Enum):
    PENDING = "PENDING"
    IMPORTED = "IMPORTED"
    DUPLICATE = "DUPLICATE"
    IGNORED = "IGNORED"


class FireRole(str, enum.Enum):
    """What part an asset account plays in the FIRE calculation."""
    AVAILABLE = "AVAILABLE"   # Can fund spending from day one
    LOCKED = "LOCKED"         # Pension and the like, unusable until an age
    EXCLUDED = "EXCLUDED"     # Held in your name but not yours (a child's savings)
    IGNORED = "IGNORED"       # Deliberately outside the model


class TransactionSource(str, enum.Enum):
    MANUAL = "MANUAL"
    CSV_IMPORT = "CSV_IMPORT"
    BANK_SYNC = "BANK_SYNC"
    API = "API"
    AI_IMPORT = "AI_IMPORT"


class ChartOfAccountsTemplate(Base):
    __tablename__ = "chart_of_accounts_templates"

    id = Column(Integer, primary_key=True, index=True)
    name = Column(String(100), unique=True, nullable=False)
    display_name = Column(String(255), nullable=False)
    description = Column(Text)
    is_active = Column(Boolean, default=True)
    is_default = Column(Boolean, default=False)
    created_at = Column(DateTime(timezone=True), server_default=func.now())
    updated_at = Column(DateTime(timezone=True), server_default=func.now(), onupdate=func.now())

    template_accounts = relationship("TemplateAccount", back_populates="template", cascade="all, delete-orphan")
    ledgers = relationship("Ledger", back_populates="chart_template")


class TemplateAccount(Base):
    __tablename__ = "template_accounts"

    id = Column(Integer, primary_key=True, index=True)
    template_id = Column(Integer, ForeignKey("chart_of_accounts_templates.id"), nullable=False)
    account_number = Column(String(10), nullable=False)
    account_name = Column(String(255), nullable=False)
    account_type = Column(SQLEnum(AccountType), nullable=False)
    parent_account_number = Column(String(10), nullable=True)
    description = Column(Text)
    is_default = Column(Boolean, default=True, comment="If true, included by default when creating ledger")
    sort_order = Column(Integer, default=0)
    created_at = Column(DateTime(timezone=True), server_default=func.now())

    template = relationship("ChartOfAccountsTemplate", back_populates="template_accounts")


class Ledger(Base):
    __tablename__ = "ledgers"

    id = Column(Integer, primary_key=True, index=True)
    name = Column(String(255), nullable=False)
    created_by = Column(Integer, ForeignKey("users.id"), nullable=False)
    chart_template_id = Column(Integer, ForeignKey("chart_of_accounts_templates.id"), nullable=True)
    created_at = Column(DateTime(timezone=True), server_default=func.now())
    is_active = Column(Boolean, default=True)

    creator = relationship("User", foreign_keys=[created_by], back_populates="created_ledgers")
    chart_template = relationship("ChartOfAccountsTemplate", back_populates="ledgers")
    members = relationship("LedgerMember", back_populates="ledger")
    accounts = relationship("Account", back_populates="ledger", cascade="all, delete-orphan")
    bank_accounts = relationship("BankAccount", back_populates="ledger")
    transactions = relationship("Transaction", back_populates="ledger")
    categories = relationship("Category", back_populates="ledger")
    budgets = relationship("Budget", back_populates="ledger")


class LedgerMember(Base):
    __tablename__ = "ledger_members"

    ledger_id = Column(Integer, ForeignKey("ledgers.id"), primary_key=True)
    user_id = Column(Integer, ForeignKey("users.id"), primary_key=True)
    role = Column(SQLEnum(LedgerRole), nullable=False, default=LedgerRole.MEMBER)
    joined_at = Column(DateTime(timezone=True), server_default=func.now())

    ledger = relationship("Ledger", back_populates="members")
    user = relationship("User", back_populates="ledger_memberships")


class User(Base):
    __tablename__ = "users"

    id = Column(Integer, primary_key=True, index=True)
    email = Column(String(255), unique=True, index=True, nullable=False)
    hashed_password = Column(String(255), nullable=False)
    full_name = Column(String(255), nullable=False)
    is_active = Column(Boolean, default=True)
    is_admin = Column(Boolean, default=False)
    # Optional personal Anthropic key, Fernet-encrypted. When set, AI features
    # run on the user's own account instead of the platform key
    ai_api_key_encrypted = Column(Text, nullable=True)
    last_active_ledger_id = Column(Integer, ForeignKey("ledgers.id"))
    created_at = Column(DateTime(timezone=True), server_default=func.now())
    updated_at = Column(DateTime(timezone=True), server_default=func.now(), onupdate=func.now())

    created_ledgers = relationship("Ledger", foreign_keys="Ledger.created_by", back_populates="creator")
    ledger_memberships = relationship("LedgerMember", back_populates="user")
    last_active_ledger = relationship("Ledger", foreign_keys=[last_active_ledger_id])
    webauthn_credentials = relationship("WebAuthnCredential", back_populates="user", cascade="all, delete-orphan")


class WebAuthnCredential(Base):
    __tablename__ = "webauthn_credentials"

    id = Column(Integer, primary_key=True, index=True)
    user_id = Column(Integer, ForeignKey("users.id"), nullable=False)
    credential_id = Column(String(1024), unique=True, nullable=False, index=True)
    public_key = Column(Text, nullable=False)
    sign_count = Column(Integer, default=0)
    credential_name = Column(String(255))
    transports = Column(Text)
    aaguid = Column(String(36))
    created_at = Column(DateTime(timezone=True), server_default=func.now())
    last_used_at = Column(DateTime(timezone=True))

    user = relationship("User", back_populates="webauthn_credentials")


class PasswordResetToken(Base):
    __tablename__ = "password_reset_tokens"

    id = Column(Integer, primary_key=True, index=True)
    user_id = Column(Integer, ForeignKey("users.id"), nullable=False)
    token = Column(String(64), unique=True, nullable=False, index=True)
    created_at = Column(DateTime(timezone=True), server_default=func.now())
    expires_at = Column(DateTime(timezone=True), nullable=False)
    used_at = Column(DateTime(timezone=True))

    user = relationship("User")


class RefreshToken(Base):
    __tablename__ = "refresh_tokens"

    id = Column(Integer, primary_key=True, index=True)
    user_id = Column(Integer, ForeignKey("users.id", ondelete="CASCADE"), nullable=False)
    token_hash = Column(String(64), unique=True, nullable=False, index=True)
    expires_at = Column(DateTime, nullable=False)
    created_at = Column(DateTime, default=datetime.utcnow)
    last_used_at = Column(DateTime, nullable=True)

    user = relationship("User")



class ApiToken(Base):
    """
    A personal key for /api/v1, used by another program.

    It acts with the rights of the user who made it and nothing more: only
    ledgers the user is still a member of, and no other route accepts it. A
    key reads unless it was made to write too, and even then it writes only
    where the user's own role allows it. Only a hash is kept; the key is
    shown once.
    """
    __tablename__ = "api_tokens"

    id = Column(Integer, primary_key=True, index=True)
    user_id = Column(Integer, ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True)
    # NULL reads every ledger the user is a member of
    ledger_id = Column(Integer, ForeignKey("ledgers.id", ondelete="CASCADE"), nullable=True)
    can_write = Column(Boolean, nullable=False, default=False)
    name = Column(String(100), nullable=False)
    # The first characters, so the user can tell keys apart
    token_prefix = Column(String(16), nullable=False)
    token_hash = Column(String(64), unique=True, nullable=False)
    expires_at = Column(DateTime, nullable=True)
    last_used_at = Column(DateTime, nullable=True)
    revoked_at = Column(DateTime, nullable=True)
    created_at = Column(DateTime, default=datetime.utcnow)

    user = relationship("User")
    ledger = relationship("Ledger")

class Account(Base):
    __tablename__ = "accounts"
    __table_args__ = (
        # account_number must be unique per ledger
        # Using tuple syntax to define composite unique constraint
        {'mysql_engine': 'InnoDB', 'mysql_charset': 'utf8mb4'},
    )

    id = Column(Integer, primary_key=True, index=True)
    ledger_id = Column(Integer, ForeignKey("ledgers.id"), nullable=False)
    account_number = Column(String(10), nullable=False)
    account_name = Column(String(255), nullable=False)
    account_type = Column(SQLEnum(AccountType), nullable=False)
    parent_account_id = Column(Integer, ForeignKey("accounts.id"), nullable=True)
    # Where market value adjustments for this account are booked. Keeping it per
    # account lets separate pots — own funds, locked pension, a child's savings —
    # accumulate on separate counter-accounts.
    value_change_account_id = Column(Integer, ForeignKey("accounts.id"), nullable=True)
    # How the FIRE projection treats this account. NULL means never classified;
    # the projection reports such accounts rather than quietly skipping them.
    fire_role = Column(SQLEnum(FireRole), nullable=True)
    # Age at which a LOCKED account becomes spendable (IPS 62, pension 67)
    fire_unlock_age = Column(Integer, nullable=True)
    # Pension capital cannot be emptied at will: IPS and a pensjonskapitalbevis
    # are paid out in equal instalments over a fixed number of years. NULL means
    # the whole balance is spendable the moment it unlocks.
    fire_payout_years = Column(Integer, nullable=True)
    # Earmarked yearly deposit into this pot, in today's kroner. An IPS takes a
    # capped annual contribution, and that money is not extra: the general
    # savings rate has to give it up. The krone is the same krone, it just
    # lands somewhere unreachable until the unlock age.
    fire_annual_contribution = Column(DECIMAL(15, 2), nullable=True)
    # An employer pension (EPK, OTP) is the exception: the employer pays it on
    # top of the wage, so it is new money and the savings rate gives up nothing
    fire_contribution_by_employer = Column(Boolean, nullable=False, default=False)
    # An aksjesparekonto: deposits come back tax-free first, the gain after
    # them is taxed when taken out
    fire_gains_tax = Column(Boolean, nullable=False, default=False)
    # Tax on each payout from pension capital: IPS is taxed as ordinary income
    # at 22, a pensjonskapitalbevis or EPK as pension income. NULL is untaxed.
    fire_payout_tax_percent = Column(DECIMAL(5, 2), nullable=True)
    # Share of market value that counts towards net wealth. Equity funds are
    # valued at 80, bank deposits at 100, a primary residence at 25.
    wealth_valuation_percent = Column(DECIMAL(5, 2), nullable=True)
    is_active = Column(Boolean, default=True)
    description = Column(Text)
    created_at = Column(DateTime(timezone=True), server_default=func.now())

    ledger = relationship("Ledger", back_populates="accounts")
    parent_account = relationship(
        "Account",
        remote_side=[id],
        foreign_keys=[parent_account_id],
        backref="sub_accounts",
    )
    journal_entries = relationship("JournalEntry", back_populates="account")
    bank_accounts = relationship("BankAccount", back_populates="account")


class BankAccount(Base):
    __tablename__ = "bank_accounts"

    id = Column(Integer, primary_key=True, index=True)
    ledger_id = Column(Integer, ForeignKey("ledgers.id"), nullable=False)
    user_id = Column(Integer, ForeignKey("users.id"), nullable=True)  # Legacy, kept for now
    account_id = Column(Integer, ForeignKey("accounts.id"), nullable=False)
    name = Column(String(255), nullable=False)
    account_type = Column(SQLEnum(BankAccountType), nullable=False)
    account_number = Column(String(50))
    balance = Column(DECIMAL(15, 2), default=0.00)
    is_active = Column(Boolean, default=True)
    created_at = Column(DateTime(timezone=True), server_default=func.now())
    updated_at = Column(DateTime(timezone=True), server_default=func.now(), onupdate=func.now())

    ledger = relationship("Ledger", back_populates="bank_accounts")
    account = relationship("Account")


class Transaction(Base):
    __tablename__ = "transactions"

    id = Column(Integer, primary_key=True, index=True)
    ledger_id = Column(Integer, ForeignKey("ledgers.id"), nullable=False)
    user_id = Column(Integer, ForeignKey("users.id"), nullable=True)  # Legacy, kept for now
    created_by = Column(Integer, ForeignKey("users.id"), nullable=True)  # Audit trail
    transaction_date = Column(Date, nullable=False)
    description = Column(String(500), nullable=False)
    reference = Column(String(100))
    is_reconciled = Column(Boolean, default=False)
    status = Column(SQLEnum(TransactionStatus), nullable=False, default=TransactionStatus.POSTED)
    source = Column(SQLEnum(TransactionSource), default=TransactionSource.MANUAL)
    source_reference = Column(String(255), nullable=True)
    # A one-off expense (a holiday, a deposit) is counted in the month it is
    # paid but kept out of the history that forecasts later months
    is_one_off = Column(Boolean, nullable=False, default=False, server_default="0")
    # Optional: most transactions belong to no project
    project_id = Column(Integer, ForeignKey("projects.id", ondelete="SET NULL"), nullable=True, index=True)
    created_at = Column(DateTime(timezone=True), server_default=func.now())
    updated_at = Column(DateTime(timezone=True), server_default=func.now(), onupdate=func.now())

    ledger = relationship("Ledger", back_populates="transactions")
    project = relationship("Project")
    creator = relationship("User", foreign_keys=[created_by])
    journal_entries = relationship("JournalEntry", back_populates="transaction", cascade="all, delete-orphan")
    receipts = relationship("Receipt", back_populates="transaction", cascade="all, delete-orphan")
    categories = relationship("Category", secondary="transaction_categories", back_populates="transactions")


class JournalEntry(Base):
    __tablename__ = "journal_entries"

    id = Column(Integer, primary_key=True, index=True)
    transaction_id = Column(Integer, ForeignKey("transactions.id"), nullable=False)
    account_id = Column(Integer, ForeignKey("accounts.id"), nullable=False)
    debit = Column(DECIMAL(15, 2), default=0.00)
    credit = Column(DECIMAL(15, 2), default=0.00)
    description = Column(String(500))
    created_at = Column(DateTime(timezone=True), server_default=func.now())

    transaction = relationship("Transaction", back_populates="journal_entries")
    account = relationship("Account", back_populates="journal_entries")


class Category(Base):
    __tablename__ = "categories"

    id = Column(Integer, primary_key=True, index=True)
    ledger_id = Column(Integer, ForeignKey("ledgers.id"), nullable=False)
    user_id = Column(Integer, ForeignKey("users.id"), nullable=True)  # Legacy, kept for now
    name = Column(String(100), nullable=False)
    color = Column(String(7))
    icon = Column(String(50))
    created_at = Column(DateTime(timezone=True), server_default=func.now())

    ledger = relationship("Ledger", back_populates="categories")
    transactions = relationship("Transaction", secondary="transaction_categories", back_populates="categories")


class ProjectType(Base):
    """A grouping of projects for analysis, e.g. holidays or trips home."""
    __tablename__ = "project_types"

    id = Column(Integer, primary_key=True, index=True)
    ledger_id = Column(Integer, ForeignKey("ledgers.id", ondelete="CASCADE"), nullable=False, index=True)
    name = Column(String(100), nullable=False)
    created_at = Column(DateTime(timezone=True), server_default=func.now())

    __table_args__ = (UniqueConstraint("ledger_id", "name", name="uq_project_type_name"),)


class Project(Base):
    """A trip or undertaking whose costs are followed across accounts."""
    __tablename__ = "projects"

    id = Column(Integer, primary_key=True, index=True)
    ledger_id = Column(Integer, ForeignKey("ledgers.id", ondelete="CASCADE"), nullable=False, index=True)
    project_type_id = Column(Integer, ForeignKey("project_types.id"), nullable=False, index=True)
    name = Column(String(150), nullable=False)
    start_date = Column(Date, nullable=True)
    end_date = Column(Date, nullable=True)
    is_closed = Column(Boolean, nullable=False, default=False, server_default="0")
    created_at = Column(DateTime(timezone=True), server_default=func.now())

    project_type = relationship("ProjectType")


class TransactionCategory(Base):
    __tablename__ = "transaction_categories"

    transaction_id = Column(Integer, ForeignKey("transactions.id"), primary_key=True)
    category_id = Column(Integer, ForeignKey("categories.id"), primary_key=True)


class Budget(Base):
    __tablename__ = "budgets"

    id = Column(Integer, primary_key=True, index=True)
    ledger_id = Column(Integer, ForeignKey("ledgers.id"), nullable=False)
    name = Column(String(255), nullable=False)
    year = Column(Integer, nullable=False)
    created_at = Column(DateTime(timezone=True), server_default=func.now())
    updated_at = Column(DateTime(timezone=True), server_default=func.now(), onupdate=func.now())
    created_by = Column(Integer, ForeignKey("users.id"), nullable=False)

    ledger = relationship("Ledger", back_populates="budgets")
    creator = relationship("User")
    lines = relationship("BudgetLine", back_populates="budget", cascade="all, delete-orphan")
    account_filters = relationship("BudgetAccountFilter", back_populates="budget", cascade="all, delete-orphan")

    @property
    def account_filter_ids(self):
        return [f.account_id for f in self.account_filters]


class BudgetAccountFilter(Base):
    __tablename__ = "budget_account_filters"

    budget_id = Column(Integer, ForeignKey("budgets.id"), primary_key=True)
    account_id = Column(Integer, ForeignKey("accounts.id"), primary_key=True)

    budget = relationship("Budget", back_populates="account_filters")


class BudgetLine(Base):
    __tablename__ = "budget_lines"

    id = Column(Integer, primary_key=True, index=True)
    budget_id = Column(Integer, ForeignKey("budgets.id"), nullable=False)
    account_id = Column(Integer, ForeignKey("accounts.id"), nullable=False)
    period = Column(Integer, nullable=False)  # 1-12 for months
    amount = Column(DECIMAL(15, 2), nullable=False, default=0)

    budget = relationship("Budget", back_populates="lines")
    account = relationship("Account")


class CSVMapping(Base):
    __tablename__ = "csv_mappings"

    id = Column(Integer, primary_key=True, index=True)
    ledger_id = Column(Integer, ForeignKey("ledgers.id"), nullable=False)
    user_id = Column(Integer, ForeignKey("users.id"), nullable=True)  # Legacy, kept for now
    name = Column(String(255), nullable=False)
    date_column = Column(String(100), nullable=False)
    description_column = Column(String(100), nullable=False)
    amount_column = Column(String(100), nullable=False)
    reference_column = Column(String(100))
    date_format = Column(String(50), default='YYYY-MM-DD')
    decimal_separator = Column(String(1), default='.')
    delimiter = Column(String(1), default=',')
    invert_amount = Column(Boolean, default=False)
    skip_rows = Column(Integer, default=0)
    created_at = Column(DateTime(timezone=True), server_default=func.now())
    updated_at = Column(DateTime(timezone=True), server_default=func.now(), onupdate=func.now())


class ImportLog(Base):
    __tablename__ = "import_logs"

    id = Column(Integer, primary_key=True, index=True)
    ledger_id = Column(Integer, ForeignKey("ledgers.id"), nullable=False)
    user_id = Column(Integer, ForeignKey("users.id"), nullable=False)  # Audit trail - who did the import
    bank_account_id = Column(Integer, ForeignKey("bank_accounts.id"), nullable=False)
    csv_mapping_id = Column(Integer, ForeignKey("csv_mappings.id"))
    file_name = Column(String(255), nullable=False)
    rows_imported = Column(Integer, default=0)
    rows_failed = Column(Integer, default=0)
    import_date = Column(DateTime(timezone=True), server_default=func.now())


class AttachmentType(str, enum.Enum):
    RECEIPT = "RECEIPT"
    INVOICE = "INVOICE"


class Receipt(Base):
    __tablename__ = "receipts"

    id = Column(Integer, primary_key=True, index=True)
    ledger_id = Column(Integer, ForeignKey("ledgers.id"), nullable=False)
    uploaded_by = Column(Integer, ForeignKey("users.id"), nullable=False)

    # File storage (LONGBLOB in database)
    file_data = deferred(Column(LargeBinary, nullable=True))
    original_filename = Column(String(255))
    file_size = Column(Integer)
    mime_type = Column(String(100))

    # Metadata
    attachment_type = Column(SQLEnum(AttachmentType), nullable=False, default=AttachmentType.RECEIPT)
    receipt_date = Column(Date, nullable=True)
    due_date = Column(Date, nullable=True)
    amount = Column(DECIMAL(10, 2), nullable=True)
    description = Column(Text, nullable=True)
    # What the bank needs to pay an invoice, digits only
    payee_account = Column(String(20), nullable=True)
    kid = Column(String(25), nullable=True)

    # Matching status
    status = Column(SQLEnum(ReceiptStatus), nullable=False, default=ReceiptStatus.PENDING)
    matched_transaction_id = Column(Integer, ForeignKey("transactions.id"), nullable=True)
    matched_at = Column(DateTime(timezone=True), nullable=True)
    matched_by = Column(Integer, ForeignKey("users.id"), nullable=True)

    # Timestamps
    created_at = Column(DateTime(timezone=True), server_default=func.now())
    updated_at = Column(DateTime(timezone=True), server_default=func.now(), onupdate=func.now())

    # AI extraction results (columns already exist in DB)
    ai_extracted_date = Column(Date, nullable=True)
    ai_extracted_amount = Column(DECIMAL(10, 2), nullable=True)
    ai_extracted_vendor = Column(String(255), nullable=True)
    ai_extracted_description = Column(Text, nullable=True)
    ai_suggested_account = Column(String(10), nullable=True)
    ai_confidence = Column(DECIMAL(3, 2), nullable=True)
    ai_processed_at = Column(DateTime(timezone=True), nullable=True)
    ai_processing_error = Column(Text, nullable=True)

    # Relationships
    ledger = relationship("Ledger")
    uploader = relationship("User", foreign_keys=[uploaded_by])
    matcher = relationship("User", foreign_keys=[matched_by])
    transaction = relationship("Transaction", foreign_keys=[matched_transaction_id])

    @property
    def payee_account_valid(self):
        from .payment_refs import account_is_valid
        return account_is_valid(self.payee_account) if self.payee_account else None

    @property
    def kid_valid(self):
        from .payment_refs import kid_is_valid
        return kid_is_valid(self.kid) if self.kid else None


class SubscriptionTier(str, enum.Enum):
    FREE = "FREE"
    BASIC = "BASIC"
    PREMIUM = "PREMIUM"


class SubscriptionStatus(str, enum.Enum):
    ACTIVE = "ACTIVE"
    CANCELLED = "CANCELLED"
    EXPIRED = "EXPIRED"
    PENDING = "PENDING"


class SubscriptionPlan(Base):
    __tablename__ = "subscription_plans"

    id = Column(Integer, primary_key=True, index=True)
    name = Column(String(100), nullable=False)
    tier = Column(SQLEnum(SubscriptionTier), nullable=False, unique=True)
    description = Column(Text)
    price_monthly = Column(DECIMAL(10, 2), nullable=False, default=0)
    price_yearly = Column(DECIMAL(10, 2), nullable=True)
    features = Column(Text)  # JSON string of features
    max_documents = Column(Integer, nullable=True)  # NULL = unlimited
    max_monthly_uploads = Column(Integer, nullable=True)  # NULL = unlimited
    max_storage_mb = Column(Integer, nullable=True)  # Attachment storage, NULL = unlimited
    is_active = Column(Boolean, default=True)
    created_at = Column(DateTime(timezone=True), server_default=func.now())
    updated_at = Column(DateTime(timezone=True), server_default=func.now(), onupdate=func.now())

    subscriptions = relationship("UserSubscription", back_populates="plan")


class UserSubscription(Base):
    __tablename__ = "user_subscriptions"

    id = Column(Integer, primary_key=True, index=True)
    user_id = Column(Integer, ForeignKey("users.id"), nullable=False)
    plan_id = Column(Integer, ForeignKey("subscription_plans.id"), nullable=False)

    # Subscription period
    status = Column(SQLEnum(SubscriptionStatus), nullable=False, default=SubscriptionStatus.ACTIVE)
    started_at = Column(DateTime(timezone=True), server_default=func.now())
    expires_at = Column(DateTime(timezone=True), nullable=True)  # NULL = never expires
    cancelled_at = Column(DateTime(timezone=True), nullable=True)

    # Pricing overrides
    discount_percentage = Column(DECIMAL(5, 2), default=0)  # 0-100
    custom_price = Column(DECIMAL(10, 2), nullable=True)  # Override price if set
    extra_storage_mb = Column(Integer, nullable=False, default=0)  # Bought on top of the plan
    is_free_forever = Column(Boolean, default=False)  # Free access permanently

    # Notes
    admin_notes = Column(Text, nullable=True)

    # Timestamps
    created_at = Column(DateTime(timezone=True), server_default=func.now())
    updated_at = Column(DateTime(timezone=True), server_default=func.now(), onupdate=func.now())

    # Relationships
    user = relationship("User")
    plan = relationship("SubscriptionPlan", back_populates="subscriptions")


class UserMonthlyUsage(Base):
    __tablename__ = "user_monthly_usage"

    id = Column(Integer, primary_key=True, index=True)
    user_id = Column(Integer, ForeignKey("users.id"), nullable=False)
    year = Column(Integer, nullable=False)
    month = Column(Integer, nullable=False)  # 1-12
    upload_count = Column(Integer, default=0)
    ai_operations_count = Column(Integer, default=0)
    created_at = Column(DateTime(timezone=True), server_default=func.now())
    updated_at = Column(DateTime(timezone=True), server_default=func.now(), onupdate=func.now())

    # Relationships
    user = relationship("User")


# Bank Integration Models

# The provider row that stands for no provider at all: the user's own device
# fetches from the bank and uploads the result. The server never holds a key
# to the bank for such a connection, and never calls the bank on its behalf.
PUSH_PROVIDER_NAME = "client_push"


class BankProvider(Base):
    __tablename__ = "bank_providers"

    id = Column(Integer, primary_key=True, index=True)
    name = Column(String(50), unique=True, nullable=False)
    display_name = Column(String(100), nullable=False)
    is_active = Column(Boolean, default=True)
    environment = Column(String(20), nullable=False)
    config_data = Column(Text, nullable=True)
    authorization_url = Column(String(500), nullable=True)
    token_url = Column(String(500), nullable=True)
    api_base_url = Column(String(500), nullable=True)
    config_notes = Column(Text, nullable=True)
    created_at = Column(DateTime(timezone=True), server_default=func.now())
    updated_at = Column(DateTime(timezone=True), server_default=func.now(), onupdate=func.now())

    connections = relationship("BankConnection", back_populates="provider")


class BankConnection(Base):
    __tablename__ = "bank_connections"

    id = Column(Integer, primary_key=True, index=True)
    ledger_id = Column(Integer, ForeignKey("ledgers.id"), nullable=False)
    bank_account_id = Column(Integer, ForeignKey("bank_accounts.id"), nullable=False)
    provider_id = Column(Integer, ForeignKey("bank_providers.id"), nullable=False)

    # External identifiers
    external_bank_id = Column(String(255), nullable=True)
    external_account_id = Column(String(255), nullable=False)
    external_account_name = Column(String(255), nullable=True)
    external_account_iban = Column(String(50), nullable=True)
    external_account_bic = Column(String(20), nullable=True)

    # OAuth tokens (encrypted)
    access_token = Column(Text, nullable=True)
    refresh_token = Column(Text, nullable=True)
    token_expires_at = Column(DateTime(timezone=True), nullable=True)

    # Connection status
    status = Column(SQLEnum(BankConnectionStatus), default=BankConnectionStatus.ACTIVE)
    connection_error = Column(Text, nullable=True)

    # Sync settings
    last_sync_at = Column(DateTime(timezone=True), nullable=True)
    last_successful_sync_at = Column(DateTime(timezone=True), nullable=True)
    auto_sync_enabled = Column(Boolean, default=True)
    sync_frequency_hours = Column(Integer, default=24)
    initial_sync_from_date = Column(Date, nullable=True)  # Limit historical data for initial sync

    # Metadata
    created_at = Column(DateTime(timezone=True), server_default=func.now())
    updated_at = Column(DateTime(timezone=True), server_default=func.now(), onupdate=func.now())
    created_by = Column(Integer, ForeignKey("users.id"), nullable=False)

    ledger = relationship("Ledger")
    bank_account = relationship("BankAccount")
    provider = relationship("BankProvider", back_populates="connections")
    creator = relationship("User")
    transactions = relationship("BankTransaction", back_populates="connection")
    sync_logs = relationship("BankSyncLog", back_populates="connection")

    @property
    def is_push(self) -> bool:
        """Filled by uploads from the user's own device, not fetched by us."""
        return bool(self.provider and self.provider.name == PUSH_PROVIDER_NAME)


class BankTransaction(Base):
    __tablename__ = "bank_transactions"

    id = Column(Integer, primary_key=True, index=True)
    bank_connection_id = Column(Integer, ForeignKey("bank_connections.id"), nullable=False)

    # External identifiers
    external_transaction_id = Column(String(255), nullable=False)

    # Transaction data
    transaction_date = Column(Date, nullable=False)
    booking_date = Column(Date, nullable=True)
    value_date = Column(Date, nullable=True)
    amount = Column(DECIMAL(15, 2), nullable=False)
    currency = Column(String(3), default="NOK")
    description = Column(Text, nullable=True)
    reference = Column(String(255), nullable=True)

    # Merchant information
    merchant_name = Column(String(255), nullable=True)
    merchant_category = Column(String(100), nullable=True)

    # Deduplication
    dedup_hash = Column(String(32), nullable=False)

    # Import status
    import_status = Column(SQLEnum(BankTransactionImportStatus), default=BankTransactionImportStatus.PENDING)
    imported_transaction_id = Column(Integer, ForeignKey("transactions.id"), nullable=True)

    # Raw data
    raw_data = Column(Text, nullable=True)
    fetched_at = Column(DateTime(timezone=True), server_default=func.now())

    connection = relationship("BankConnection", back_populates="transactions")
    imported_transaction = relationship("Transaction")


class BankSyncLog(Base):
    __tablename__ = "bank_sync_logs"

    id = Column(Integer, primary_key=True, index=True)
    bank_connection_id = Column(Integer, ForeignKey("bank_connections.id"), nullable=False)

    # Sync operation
    sync_type = Column(SQLEnum(BankSyncType), nullable=False)
    sync_status = Column(SQLEnum(BankSyncStatus), nullable=False)

    # Results
    transactions_fetched = Column(Integer, default=0)
    transactions_imported = Column(Integer, default=0)
    transactions_duplicate = Column(Integer, default=0)

    # Date range
    sync_from_date = Column(Date, nullable=True)
    sync_to_date = Column(Date, nullable=True)

    # Error handling
    error_message = Column(Text, nullable=True)
    error_code = Column(String(50), nullable=True)

    # Timing
    started_at = Column(DateTime(timezone=True), nullable=False)
    completed_at = Column(DateTime(timezone=True), nullable=True)
    duration_seconds = Column(Integer, nullable=True)

    # Who triggered
    triggered_by = Column(Integer, ForeignKey("users.id"), nullable=True)

    connection = relationship("BankConnection", back_populates="sync_logs")
    trigger_user = relationship("User")


class OAuthState(Base):
    __tablename__ = "oauth_states"

    id = Column(Integer, primary_key=True, index=True)
    state_token = Column(String(64), unique=True, nullable=False)
    user_id = Column(Integer, ForeignKey("users.id"), nullable=False)
    ledger_id = Column(Integer, ForeignKey("ledgers.id"), nullable=False)
    bank_account_id = Column(Integer, ForeignKey("bank_accounts.id"), nullable=False)
    provider_id = Column(Integer, ForeignKey("bank_providers.id"), nullable=False)
    external_bank_id = Column(String(100), nullable=True)  # ASPSP ID like "NO_BANK_NORWEGIAN"
    initial_sync_from_date = Column(Date, nullable=True)  # Limit historical data for initial sync

    created_at = Column(DateTime(timezone=True), server_default=func.now())
    expires_at = Column(DateTime(timezone=True), nullable=False)
    used_at = Column(DateTime(timezone=True), nullable=True)
    accounts_data = Column(Text, nullable=True)  # JSON array of accounts from OAuth provider

    user = relationship("User")
    ledger = relationship("Ledger")
    bank_account = relationship("BankAccount")
    provider = relationship("BankProvider")


class PlannedTransactionStatus(str, enum.Enum):
    OPEN = "OPEN"
    MATCHED = "MATCHED"
    CANCELLED = "CANCELLED"


class PlannedTransaction(Base):
    __tablename__ = "planned_transactions"

    id = Column(Integer, primary_key=True, index=True)
    ledger_id = Column(Integer, ForeignKey("ledgers.id"), nullable=False)
    receipt_id = Column(Integer, ForeignKey("receipts.id"), nullable=True)

    description = Column(String(500), nullable=False)
    expected_date = Column(Date, nullable=False, index=True)
    amount = Column(DECIMAL(15, 2), nullable=False)
    suggested_account_id = Column(Integer, ForeignKey("accounts.id"), nullable=True)

    status = Column(SQLEnum(PlannedTransactionStatus), nullable=False, default=PlannedTransactionStatus.OPEN)
    matched_transaction_id = Column(Integer, ForeignKey("transactions.id"), nullable=True)

    created_by = Column(Integer, ForeignKey("users.id"), nullable=True)
    created_at = Column(DateTime(timezone=True), server_default=func.now())
    updated_at = Column(DateTime(timezone=True), server_default=func.now(), onupdate=func.now())

    ledger = relationship("Ledger")
    receipt = relationship("Receipt")
    suggested_account = relationship("Account")
    matched_transaction = relationship("Transaction", foreign_keys=[matched_transaction_id])
    creator = relationship("User", foreign_keys=[created_by])


class SettlementSettings(Base):
    """Per-ledger configuration for the monthly settlement calculation.

    Feature is opt-in: no row, or is_enabled=False, means the calculation is
    unavailable for that ledger. Works for a single person (one member at 100%)
    as well as shared ledgers.
    """
    __tablename__ = "settlement_settings"

    id = Column(Integer, primary_key=True, index=True)
    ledger_id = Column(Integer, ForeignKey("ledgers.id"), nullable=False, unique=True)
    is_enabled = Column(Boolean, nullable=False, default=False)
    # Bank/asset account the shared expenses are paid from
    operating_account_id = Column(Integer, ForeignKey("accounts.id"), nullable=True)
    # Months of history used to estimate variable spending
    variable_lookback_months = Column(Integer, nullable=False, default=3)
    # First month whose over- or underpayment is carried forward. Anything
    # before it is taken to be settled between the members already, so the
    # running balance starts from zero here instead of from the ledger's
    # first day. NULL switches the carry off.
    carry_start = Column(Date, nullable=True)
    # Day of the month the credit card invoice falls due. The purchases were
    # charged to the members a month earlier, so this is only about whether
    # the cash is in the account in time.
    card_due_day = Column(Integer, nullable=False, default=15)
    # Lowest balance the day-by-day projection may reach; contributions are
    # raised until it holds
    min_balance = Column(DECIMAL(15, 2), nullable=False, default=0)

    created_at = Column(DateTime(timezone=True), server_default=func.now())
    updated_at = Column(DateTime(timezone=True), server_default=func.now(), onupdate=func.now())

    ledger = relationship("Ledger")
    operating_account = relationship("Account")
    members = relationship("SettlementMember", back_populates="settings", cascade="all, delete-orphan")
    excluded_accounts = relationship("SettlementExcludedAccount", back_populates="settings", cascade="all, delete-orphan")
    one_off_accounts = relationship("SettlementOneOffAccount", back_populates="settings", cascade="all, delete-orphan")
    fixed_payments = relationship("SettlementFixedPayment", back_populates="settings", cascade="all, delete-orphan")


class SettlementMember(Base):
    __tablename__ = "settlement_members"
    __table_args__ = (UniqueConstraint("settings_id", "user_id", name="uq_settlement_member"),)

    id = Column(Integer, primary_key=True, index=True)
    settings_id = Column(Integer, ForeignKey("settlement_settings.id"), nullable=False)
    user_id = Column(Integer, ForeignKey("users.id"), nullable=False)
    share_percent = Column(DECIMAL(5, 2), nullable=False)
    # Account where this member's contributions are credited and personal
    # withdrawals from the operating account are debited
    deposit_account_id = Column(Integer, ForeignKey("accounts.id"), nullable=True)
    # Day of the month the member's contribution usually arrives, used for
    # the day-by-day cash projection
    deposit_day = Column(Integer, nullable=True)

    settings = relationship("SettlementSettings", back_populates="members")
    user = relationship("User")
    deposit_account = relationship("Account")


class SettlementExcludedAccount(Base):
    """Expense accounts left out of the shared-cost calculation."""
    __tablename__ = "settlement_excluded_accounts"

    settings_id = Column(Integer, ForeignKey("settlement_settings.id"), primary_key=True)
    account_id = Column(Integer, ForeignKey("accounts.id"), primary_key=True)

    settings = relationship("SettlementSettings", back_populates="excluded_accounts")
    account = relationship("Account")


class SettlementOneOffAccount(Base):
    """Expense accounts whose every entry is a one-off (holidays, say):
    still a shared cost when paid, but never used to forecast later months."""
    __tablename__ = "settlement_one_off_accounts"

    settings_id = Column(Integer, ForeignKey("settlement_settings.id"), primary_key=True)
    account_id = Column(Integer, ForeignKey("accounts.id"), primary_key=True)

    settings = relationship("SettlementSettings", back_populates="one_off_accounts")
    account = relationship("Account")


class SettlementFixedPayment(Base):
    """A payment with a known schedule: a loan instalment or a payment plan.

    The amount comes from the agreement, not from history. A month's
    instalment counts as paid once a repayment is booked on the loan account
    that month, so a new payee name or a refinanced loan cannot be mistaken
    for a bill that is still to come.
    """
    __tablename__ = "settlement_fixed_payments"

    id = Column(Integer, primary_key=True, index=True)
    settings_id = Column(Integer, ForeignKey("settlement_settings.id"), nullable=False)
    name = Column(String(200), nullable=False)
    # Liability account the instalment is booked against
    account_id = Column(Integer, ForeignKey("accounts.id"), nullable=False)
    # Bank account the money is drawn from
    paid_from_account_id = Column(Integer, ForeignKey("accounts.id"), nullable=True)
    due_day = Column(Integer, nullable=False)
    # Full instalment: principal, interest and fees
    amount = Column(DECIMAL(15, 2), nullable=False)
    # First day of the month of the first instalment
    first_month = Column(Date, nullable=False)
    # The first instalment often differs (interest for a broken period)
    first_amount = Column(DECIMAL(15, 2), nullable=True)
    # NULL runs until the agreement is removed
    payment_count = Column(Integer, nullable=True)

    settings = relationship("SettlementSettings", back_populates="fixed_payments")
    account = relationship("Account", foreign_keys=[account_id])
    paid_from_account = relationship("Account", foreign_keys=[paid_from_account_id])


class FireObligationKind(str, enum.Enum):
    LOAN = "LOAN"
    CHILD_SUPPORT = "CHILD_SUPPORT"
    OTHER = "OTHER"


class FireSettings(Base):
    """Per-ledger assumptions behind the FIRE projection.

    Rates are stored rather than hard-coded because every one of them is a
    matter of opinion, and the Norwegian wealth tax brackets are rewritten
    most autumns.
    """
    __tablename__ = "fire_settings"

    id = Column(Integer, primary_key=True, index=True)
    ledger_id = Column(Integer, ForeignKey("ledgers.id"), nullable=False, unique=True)
    is_enabled = Column(Boolean, nullable=False, default=False)

    # Needed because locked capital unlocks by age, not by date
    birth_date = Column(Date, nullable=True)
    horizon_age = Column(Integer, nullable=False, default=95)
    target_retirement_date = Column(Date, nullable=True)

    swr_percent = Column(DECIMAL(5, 2), nullable=False, default=4.00)
    inflation_percent = Column(DECIMAL(5, 2), nullable=False, default=2.50)
    expected_return_percent = Column(DECIMAL(5, 2), nullable=False, default=7.00)
    # Unused by the deterministic projection; the Monte Carlo pass will sample
    # from these
    return_volatility_percent = Column(DECIMAL(5, 2), nullable=False, default=15.00)
    inflation_volatility_percent = Column(DECIMAL(5, 2), nullable=False, default=1.50)

    # Spending and income are read off the ledger over this window
    lookback_months = Column(Integer, nullable=False, default=12)
    # Household costs usually live in a shared ledger; this is the share of it
    # that falls on the owner of this one
    shared_ledger_id = Column(Integer, ForeignKey("ledgers.id"), nullable=True)
    shared_share_percent = Column(DECIMAL(5, 2), nullable=True)

    wealth_tax_threshold = Column(DECIMAL(15, 2), nullable=False, default=1760000)
    wealth_tax_rate_percent = Column(DECIMAL(6, 3), nullable=False, default=1.000)
    wealth_tax_step2_threshold = Column(DECIMAL(15, 2), nullable=True, default=20700000)
    wealth_tax_step2_rate_percent = Column(DECIMAL(6, 3), nullable=True, default=1.100)
    # Brackets have historically followed wage growth; if they stop, the tax
    # creeps down the income scale on its own
    wealth_tax_index_threshold = Column(Boolean, nullable=False, default=True)
    # On gains taken out of an aksjesparekonto: 22 % times the 1.72 gross-up
    gains_tax_percent = Column(DECIMAL(5, 2), nullable=False, default=37.84)
    # How sure the Monte Carlo answer has to be: the share of random paths
    # in which the money lasts to the horizon
    mc_success_percent = Column(DECIMAL(5, 2), nullable=False, default=90)

    created_at = Column(DateTime(timezone=True), server_default=func.now())
    updated_at = Column(DateTime(timezone=True), server_default=func.now(), onupdate=func.now())

    ledger = relationship("Ledger", foreign_keys=[ledger_id])
    shared_ledger = relationship("Ledger", foreign_keys=[shared_ledger_id])
    obligations = relationship(
        "FireObligation", back_populates="settings",
        cascade="all, delete-orphan", order_by="FireObligation.id",
    )
    excluded_accounts = relationship(
        "FireExcludedAccount", back_populates="settings", cascade="all, delete-orphan"
    )
    income_streams = relationship(
        "FireIncomeStream", back_populates="settings",
        cascade="all, delete-orphan", order_by="FireIncomeStream.start_age",
    )


class FireObligation(Base):
    """A cost that stops on a known date.

    These are kept apart from ordinary spending because the date they end is
    the whole point: a loan that runs out at 58 and child support that stops
    at 18 change what retiring at 50 costs.

    A loan may be given either as a flat monthly amount with an end date, or
    as balance plus interest, in which case the payoff date is amortised out.

    The two account links do different jobs and neither implies the other:

      * `account_id` is where the remaining balance is read from, so a loan
        tracks the ledger instead of a figure typed in once and forgotten.
      * `cost_account_id` is where the cost is *already booked*. Whatever the
        obligation pays for shows up in the ledger too — a mortgage as interest
        on 7101, child support as an expense of its own — and counting both the
        obligation and the booking would charge the same krone twice. The
        spending base leaves that account out.

    Either may point into another ledger. A shared mortgage is booked in the
    household's ledger and is still a claim on this person's income.
    """
    __tablename__ = "fire_obligations"

    id = Column(Integer, primary_key=True, index=True)
    settings_id = Column(Integer, ForeignKey("fire_settings.id"), nullable=False)
    name = Column(String(255), nullable=False)
    kind = Column(SQLEnum(FireObligationKind), nullable=False, default=FireObligationKind.OTHER)
    account_id = Column(Integer, ForeignKey("accounts.id"), nullable=True)
    cost_account_id = Column(Integer, ForeignKey("accounts.id"), nullable=True)

    monthly_amount = Column(DECIMAL(15, 2), nullable=False, default=0)
    balance = Column(DECIMAL(15, 2), nullable=True)
    interest_percent = Column(DECIMAL(6, 4), nullable=True)
    # Payments begin here. A loan on deferment, like a study loan abroad,
    # gathers interest until then without being paid on
    start_date = Column(Date, nullable=True)
    end_date = Column(Date, nullable=True)

    # Child support follows the index; a fixed-term loan payment does not
    inflation_adjusted = Column(Boolean, nullable=False, default=False)
    # When it ends, does the money go into savings or into living better?
    frees_up_cash = Column(Boolean, nullable=False, default=True)
    # Counts against net wealth for the wealth tax
    counts_as_debt = Column(Boolean, nullable=False, default=True)
    is_active = Column(Boolean, nullable=False, default=True)

    created_at = Column(DateTime(timezone=True), server_default=func.now())
    updated_at = Column(DateTime(timezone=True), server_default=func.now(), onupdate=func.now())

    settings = relationship("FireSettings", back_populates="obligations")
    account = relationship("Account", foreign_keys=[account_id])
    cost_account = relationship("Account", foreign_keys=[cost_account_id])


class FireIncomeStream(Base):
    """A pension that arrives as income rather than as a balance you hold.

    Folketrygd and a public tjenestepensjon have no account in the ledger —
    there is nothing to draw down, only a payment that starts on a birthday
    and, for most of them, never stops. Modelling them as capital would be
    wrong twice over: they cannot be spent early, and they are not taxed as
    wealth.

    Kept apart from FireObligation because the sign is not the only
    difference: an obligation ends on a date and may amortise, a stream
    starts at an age and usually runs for life.
    """
    __tablename__ = "fire_income_streams"

    id = Column(Integer, primary_key=True, index=True)
    settings_id = Column(Integer, ForeignKey("fire_settings.id"), nullable=False)
    name = Column(String(255), nullable=False)
    # Today's kroner per month, before the tax below
    monthly_amount = Column(DECIMAL(15, 2), nullable=False, default=0)
    # Effective tax on it; NULL or 0 means the amount is already net
    tax_percent = Column(DECIMAL(5, 2), nullable=True)
    start_age = Column(Integer, nullable=False)
    # NULL means for life
    end_age = Column(Integer, nullable=True)
    # Folketrygd follows G; a fixed annuity does not
    inflation_adjusted = Column(Boolean, nullable=False, default=True)
    is_active = Column(Boolean, nullable=False, default=True)

    created_at = Column(DateTime(timezone=True), server_default=func.now())
    updated_at = Column(DateTime(timezone=True), server_default=func.now(), onupdate=func.now())

    settings = relationship("FireSettings", back_populates="income_streams")


class FireExcludedAccount(Base):
    """Income or expense accounts left out of the spending and income base."""
    __tablename__ = "fire_excluded_accounts"

    settings_id = Column(Integer, ForeignKey("fire_settings.id"), primary_key=True)
    account_id = Column(Integer, ForeignKey("accounts.id"), primary_key=True)

    settings = relationship("FireSettings", back_populates="excluded_accounts")
    account = relationship("Account")


class MarketValueMapping(Base):
    """Which ledger account an account read off a broker screenshot belongs to.

    Kron calls the account "Fire", the ledger calls it "1610 Kron ASK Fire".
    The user links them once; every later screenshot is linked already.
    """
    __tablename__ = "market_value_mappings"
    __table_args__ = (UniqueConstraint("ledger_id", "provider", "external_name", name="uq_market_value_mapping"),)

    id = Column(Integer, primary_key=True, index=True)
    ledger_id = Column(Integer, ForeignKey("ledgers.id"), nullable=False)
    # Lower-cased, so "Nordnet" and "nordnet" are one key
    provider = Column(String(100), nullable=False, default="")
    external_name = Column(String(200), nullable=False)
    account_id = Column(Integer, ForeignKey("accounts.id"), nullable=False)
    updated_at = Column(DateTime(timezone=True), server_default=func.now(), onupdate=func.now())
