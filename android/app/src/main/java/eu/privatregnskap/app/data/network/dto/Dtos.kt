package eu.privatregnskap.app.data.network.dto

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class TokenResponse(
    @Json(name = "access_token") val accessToken: String,
    @Json(name = "token_type") val tokenType: String,
    @Json(name = "refresh_token") val refreshToken: String? = null
)

@JsonClass(generateAdapter = true)
data class RefreshRequest(
    @Json(name = "refresh_token") val refreshToken: String
)

@JsonClass(generateAdapter = true)
data class UserResponse(
    val id: Int,
    val email: String,
    @Json(name = "full_name") val fullName: String,
    @Json(name = "is_active") val isActive: Boolean
)

@JsonClass(generateAdapter = true)
data class LedgerResponse(
    val id: Int,
    val name: String,
    @Json(name = "user_role") val userRole: String
)

@JsonClass(generateAdapter = true)
data class AccountInEntryDto(
    val id: Int,
    @Json(name = "account_number") val accountNumber: String,
    @Json(name = "account_name") val accountName: String,
    @Json(name = "account_type") val accountType: String
)

@JsonClass(generateAdapter = true)
data class JournalEntryResponse(
    val id: Int,
    @Json(name = "account_id") val accountId: Int,
    val account: AccountInEntryDto?,
    val debit: Double?,
    val credit: Double?,
    /** Per-line note, which often carries the reason the voucher exists */
    val description: String? = null
)

@JsonClass(generateAdapter = true)
data class TransactionResponse(
    val id: Int,
    val description: String,
    @Json(name = "transaction_date") val transactionDate: String,
    val reference: String?,
    val status: String,
    val source: String?,
    @Json(name = "is_reconciled") val isReconciled: Boolean,
    @Json(name = "source_reference") val sourceReference: String? = null,
    @Json(name = "created_at") val createdAt: String? = null,
    @Json(name = "journal_entries") val journalEntries: List<JournalEntryResponse> = emptyList(),
    /** Counted in the month it is paid, kept out of later forecasts */
    @Json(name = "is_one_off") val isOneOff: Boolean = false,
    /** Optional project (a holiday, a trip); most transactions have none */
    @Json(name = "project_id") val projectId: Int? = null
)

@JsonClass(generateAdapter = true)
data class OneOffRequest(
    @Json(name = "is_one_off") val isOneOff: Boolean
)

@JsonClass(generateAdapter = true)
data class PasskeyClientErrorRequest(
    val stage: String,
    @Json(name = "error_type") val errorType: String,
    val message: String? = null,
    @Json(name = "app_version") val appVersion: String? = null
)

/** A null projectId is left out of the JSON, which the server reads as "no project" */
@JsonClass(generateAdapter = true)
data class ProjectRequest(
    @Json(name = "project_id") val projectId: Int?
)

@JsonClass(generateAdapter = true)
data class ProjectResponse(
    val id: Int,
    val name: String,
    @Json(name = "project_type_id") val projectTypeId: Int,
    @Json(name = "project_type_name") val projectTypeName: String,
    @Json(name = "start_date") val startDate: String? = null,
    @Json(name = "end_date") val endDate: String? = null,
    @Json(name = "is_closed") val isClosed: Boolean = false
)

// Project report: the server sends Decimal amounts as strings
@JsonClass(generateAdapter = true)
data class ProjectReportAccount(
    @Json(name = "account_id") val accountId: Int? = null,
    @Json(name = "account_number") val accountNumber: String,
    @Json(name = "account_name") val accountName: String,
    val amount: String
)

@JsonClass(generateAdapter = true)
data class ProjectReportLine(
    val id: Int,
    val name: String,
    @Json(name = "project_type_id") val projectTypeId: Int,
    @Json(name = "project_type_name") val projectTypeName: String,
    @Json(name = "start_date") val startDate: String? = null,
    @Json(name = "end_date") val endDate: String? = null,
    @Json(name = "is_closed") val isClosed: Boolean = false,
    @Json(name = "total_expense") val totalExpense: String,
    val days: Int? = null,
    @Json(name = "per_day") val perDay: String? = null,
    val accounts: List<ProjectReportAccount> = emptyList()
)

@JsonClass(generateAdapter = true)
data class ProjectTypeYear(
    @Json(name = "project_type_id") val projectTypeId: Int,
    @Json(name = "project_type_name") val projectTypeName: String,
    val year: Int,
    @Json(name = "total_expense") val totalExpense: String,
    @Json(name = "project_count") val projectCount: Int
)

@JsonClass(generateAdapter = true)
data class ProjectReportResponse(
    val projects: List<ProjectReportLine> = emptyList(),
    @Json(name = "by_type_year") val byTypeYear: List<ProjectTypeYear> = emptyList()
)

@JsonClass(generateAdapter = true)
data class ProjectDrilldownEntry(
    val id: Int,
    val date: String,
    val description: String,
    @Json(name = "project_name") val projectName: String? = null,
    @Json(name = "account_number") val accountNumber: String,
    @Json(name = "account_name") val accountName: String,
    val amount: Double
)

@JsonClass(generateAdapter = true)
data class BiometricTokenResponse(
    @Json(name = "refresh_token") val refreshToken: String
)

@JsonClass(generateAdapter = true)
data class PasskeyLoginBeginRequest(
    val email: String?
)

@JsonClass(generateAdapter = true)
data class PasswordResetRequest(
    val email: String
)

@JsonClass(generateAdapter = true)
data class AccountResponse(
    val id: Int,
    @Json(name = "account_number") val accountNumber: String,
    @Json(name = "account_name") val accountName: String,
    @Json(name = "account_type") val accountType: String
)

@JsonClass(generateAdapter = true)
data class PostingQueueResponse(
    val transactions: List<TransactionResponse>,
    val total: Int,
    val skip: Int,
    val limit: Int,
    /** Keyed by transaction id as a string, because JSON object keys are strings. */
    val suggestions: Map<String, List<PostingSuggestionDto>> = emptyMap()
)

@JsonClass(generateAdapter = true)
data class PostingSuggestionDto(
    @Json(name = "account_id") val accountId: Int,
    @Json(name = "account_number") val accountNumber: String,
    @Json(name = "account_name") val accountName: String,
    @Json(name = "times_used") val timesUsed: Int,
    @Json(name = "last_used") val lastUsed: String
)

@JsonClass(generateAdapter = true)
data class ChainSuggestionDto(
    @Json(name = "primary_transaction_id") val primaryTransactionId: Int,
    @Json(name = "secondary_transaction_id") val secondaryTransactionId: Int,
    @Json(name = "primary_description") val primaryDescription: String,
    @Json(name = "secondary_description") val secondaryDescription: String,
    @Json(name = "primary_account_name") val primaryAccountName: String,
    @Json(name = "secondary_account_name") val secondaryAccountName: String,
    val amount: Double,
    @Json(name = "primary_date") val primaryDate: String,
    @Json(name = "secondary_date") val secondaryDate: String,
    val confidence: String
)

@JsonClass(generateAdapter = true)
data class ChainSuggestionsResponse(
    val suggestions: List<ChainSuggestionDto>,
    val total: Int
)

@JsonClass(generateAdapter = true)
data class ChainRequest(
    @Json(name = "primary_transaction_id") val primaryTransactionId: Int,
    @Json(name = "secondary_transaction_id") val secondaryTransactionId: Int,
    @Json(name = "auto_post") val autoPost: Boolean = false
)

@JsonClass(generateAdapter = true)
data class JournalEntryUpdate(
    @Json(name = "account_id") val accountId: Int,
    val debit: Double,
    val credit: Double
)

@JsonClass(generateAdapter = true)
data class UpdateTransactionRequest(
    @Json(name = "transaction_date") val transactionDate: String,
    val description: String,
    val reference: String?,
    @Json(name = "journal_entries") val journalEntries: List<JournalEntryUpdate>
)

@JsonClass(generateAdapter = true)
data class PasskeyCredentialResponse(
    val id: Int,
    @Json(name = "credential_name") val credentialName: String?,
    @Json(name = "created_at") val createdAt: String,
    @Json(name = "last_used_at") val lastUsedAt: String?
)

@JsonClass(generateAdapter = true)
data class PasskeyRegisterBeginRequest(
    @Json(name = "credential_name") val credentialName: String?
)

@JsonClass(generateAdapter = true)
data class AttachmentResponse(
    val id: Int,
    @Json(name = "attachment_type") val attachmentType: String,
    @Json(name = "original_filename") val originalFilename: String?,
    @Json(name = "file_size") val fileSize: Int?,
    @Json(name = "mime_type") val mimeType: String?,
    @Json(name = "receipt_date") val receiptDate: String?,
    @Json(name = "due_date") val dueDate: String?,
    val amount: Double?,
    val description: String?,
    val status: String,
    @Json(name = "matched_transaction_id") val matchedTransactionId: Int?,
    @Json(name = "ai_extracted_vendor") val aiExtractedVendor: String?,
    @Json(name = "ai_extracted_description") val aiExtractedDescription: String?,
    @Json(name = "ai_extracted_amount") val aiExtractedAmount: Double?,
    @Json(name = "ai_extracted_date") val aiExtractedDate: String?,
    @Json(name = "ai_confidence") val aiConfidence: Double?,
    @Json(name = "ai_suggested_account") val aiSuggestedAccount: String?,
    /** Set once an interpretation has run, even one that found no vendor */
    @Json(name = "ai_processed_at") val aiProcessedAt: String? = null,
    @Json(name = "created_at") val createdAt: String,
    /** What the bank needs to pay an invoice, digits only */
    @Json(name = "payee_account") val payeeAccount: String? = null,
    val kid: String? = null,
    /** Check digit results; null when the field is empty */
    @Json(name = "payee_account_valid") val payeeAccountValid: Boolean? = null,
    @Json(name = "kid_valid") val kidValid: Boolean? = null
)

@JsonClass(generateAdapter = true)
data class BudgetDrilldownEntry(
    val id: Int,
    val date: String,
    val description: String,
    val status: String,
    val debit: Double,
    val credit: Double,
    val amount: Double
)

@JsonClass(generateAdapter = true)
data class MatchSuggestionResponse(
    val transaction: TransactionResponse,
    val score: Int,
    val reasons: List<String>
)

@JsonClass(generateAdapter = true)
data class BudgetResponse(
    val id: Int,
    val name: String,
    val year: Int
)

@JsonClass(generateAdapter = true)
data class BudgetMonthData(
    val month: Int,
    val budget: Double,
    val actual: Double,
    val variance: Double
)

@JsonClass(generateAdapter = true)
data class BudgetReportLine(
    @Json(name = "account_id") val accountId: Int,
    @Json(name = "account_number") val accountNumber: String,
    @Json(name = "account_name") val accountName: String,
    @Json(name = "account_type") val accountType: String,
    val months: List<BudgetMonthData>,
    @Json(name = "total_budget") val totalBudget: Double,
    @Json(name = "total_actual") val totalActual: Double,
    @Json(name = "total_variance") val totalVariance: Double
)

@JsonClass(generateAdapter = true)
data class BudgetReportResponse(
    val budget: BudgetResponse,
    val lines: List<BudgetReportLine>
)

// ─── Settlement ──────────────────────────────────────────────────────────────
// Monetary fields are serialised as decimal strings by the backend.

@JsonClass(generateAdapter = true)
data class SettlementTotals(
    val booked: String,
    @Json(name = "booked_fixed") val bookedFixed: String,
    @Json(name = "booked_variable") val bookedVariable: String,
    @Json(name = "excluded_booked") val excludedBooked: String,
    @Json(name = "planned_remaining") val plannedRemaining: String,
    @Json(name = "recurring_remaining") val recurringRemaining: String,
    @Json(name = "variable_remaining") val variableRemaining: String,
    @Json(name = "typical_variable_month") val typicalVariableMonth: String,
    @Json(name = "forecast_total") val forecastTotal: String,
    @Json(name = "asset_purchases") val assetPurchases: String? = null,
    @Json(name = "one_off_booked") val oneOffBooked: String? = null,
    @Json(name = "one_off_history") val oneOffHistory: String? = null
)

@JsonClass(generateAdapter = true)
data class SettlementPlannedLine(
    @Json(name = "planned_transaction_id") val plannedTransactionId: Int,
    @Json(name = "receipt_id") val receiptId: Int? = null,
    val description: String,
    @Json(name = "expected_date") val expectedDate: String,
    val amount: String,
    val overdue: Boolean
)

@JsonClass(generateAdapter = true)
data class SettlementRecurringLine(
    val key: String,
    val description: String,
    @Json(name = "expected_day") val expectedDay: Int,
    val amount: String,
    @Json(name = "period_months") val periodMonths: Int
)

@JsonClass(generateAdapter = true)
data class SettlementMemberResult(
    @Json(name = "user_id") val userId: Int,
    @Json(name = "full_name") val fullName: String,
    @Json(name = "share_percent") val sharePercent: String,
    @Json(name = "deposit_account_id") val depositAccountId: Int? = null,
    @Json(name = "share_amount") val shareAmount: String,
    @Json(name = "own_withdrawals") val ownWithdrawals: String,
    val contributed: String,
    @Json(name = "recommended_transfer") val recommendedTransfer: String
)

@JsonClass(generateAdapter = true)
data class SettlementCreditCard(
    @Json(name = "bank_account_id") val bankAccountId: Int,
    val name: String,
    @Json(name = "account_id") val accountId: Int,
    val owed: String
)

@JsonClass(generateAdapter = true)
data class SettlementLiquidity(
    @Json(name = "operating_balance") val operatingBalance: String? = null,
    @Json(name = "credit_cards") val creditCards: List<SettlementCreditCard>,
    @Json(name = "credit_card_owed_total") val creditCardOwedTotal: String,
    /** What the card company has invoiced; the owed total also holds purchases
     *  made since the statement closed, which fall due a month later. */
    @Json(name = "card_invoiced") val cardInvoiced: String? = null
)

@JsonClass(generateAdapter = true)
data class SettlementCalculationResponse(
    @Json(name = "ledger_id") val ledgerId: Int,
    val month: String,
    @Json(name = "as_of") val asOf: String,
    @Json(name = "days_remaining") val daysRemaining: Int,
    @Json(name = "month_complete") val monthComplete: Boolean,
    @Json(name = "operating_account_id") val operatingAccountId: Int? = null,
    @Json(name = "excluded_account_ids") val excludedAccountIds: List<Int>,
    @Json(name = "one_off_account_ids") val oneOffAccountIds: List<Int> = emptyList(),
    val totals: SettlementTotals,
    val planned: List<SettlementPlannedLine>,
    /** Card statements, held out of the cost base but reported so the figure
     *  is visible rather than silently dropped. */
    @Json(name = "card_statements") val cardStatements: List<SettlementPlannedLine> = emptyList(),
    val recurring: List<SettlementRecurringLine>,
    val members: List<SettlementMemberResult>,
    val liquidity: SettlementLiquidity
)

// ─── Settlement settings ─────────────────────────────────────────────────────

@JsonClass(generateAdapter = true)
data class LedgerMemberResponse(
    @Json(name = "user_id") val userId: Int,
    val role: String,
    val user: UserResponse
)

@JsonClass(generateAdapter = true)
data class SettlementMemberConfig(
    @Json(name = "user_id") val userId: Int,
    @Json(name = "full_name") val fullName: String,
    val email: String,
    @Json(name = "share_percent") val sharePercent: String,
    @Json(name = "deposit_account_id") val depositAccountId: Int? = null
)

@JsonClass(generateAdapter = true)
data class SettlementSettingsResponse(
    @Json(name = "ledger_id") val ledgerId: Int,
    @Json(name = "is_enabled") val isEnabled: Boolean,
    @Json(name = "operating_account_id") val operatingAccountId: Int? = null,
    @Json(name = "variable_lookback_months") val variableLookbackMonths: Int,
    val members: List<SettlementMemberConfig>,
    @Json(name = "excluded_account_ids") val excludedAccountIds: List<Int>,
    @Json(name = "one_off_account_ids") val oneOffAccountIds: List<Int> = emptyList(),
    @Json(name = "updated_at") val updatedAt: String? = null
)

@JsonClass(generateAdapter = true)
data class SettlementMemberInput(
    @Json(name = "user_id") val userId: Int,
    @Json(name = "share_percent") val sharePercent: Double,
    @Json(name = "deposit_account_id") val depositAccountId: Int? = null
)

@JsonClass(generateAdapter = true)
data class SettlementSettingsRequest(
    @Json(name = "is_enabled") val isEnabled: Boolean,
    @Json(name = "operating_account_id") val operatingAccountId: Int? = null,
    @Json(name = "variable_lookback_months") val variableLookbackMonths: Int,
    val members: List<SettlementMemberInput>,
    @Json(name = "excluded_account_ids") val excludedAccountIds: List<Int>,
    @Json(name = "one_off_account_ids") val oneOffAccountIds: List<Int>? = null
)

// ─── Ledger creation ─────────────────────────────────────────────────────────

@JsonClass(generateAdapter = true)
data class ChartTemplateResponse(
    val id: Int,
    val name: String,
    @Json(name = "display_name") val displayName: String,
    val description: String? = null
)

@JsonClass(generateAdapter = true)
data class BankAccountSetupRequest(
    val name: String,
    @Json(name = "account_type") val accountType: String,
    @Json(name = "account_number") val accountNumber: String? = null
)

@JsonClass(generateAdapter = true)
data class CreateLedgerRequest(
    val name: String,
    @Json(name = "chart_template_id") val chartTemplateId: Int? = null,
    @Json(name = "bank_accounts") val bankAccounts: List<BankAccountSetupRequest>? = null
)

// ─── CSV import ──────────────────────────────────────────────────────────────

@JsonClass(generateAdapter = true)
data class BankAccountResponse(
    val id: Int,
    val name: String,
    @Json(name = "account_type") val accountType: String,
    @Json(name = "account_number") val accountNumber: String? = null
)

@JsonClass(generateAdapter = true)
data class CsvPreviewResponse(
    val columns: List<String>,
    val preview: List<List<String>>,
    @Json(name = "total_rows") val totalRows: Int
)

@JsonClass(generateAdapter = true)
data class CsvImportResultResponse(
    val message: String,
    val imported: Int,
    val failed: Int,
    val errors: List<String> = emptyList()
)

@JsonClass(generateAdapter = true)
data class CsvMappingResponse(
    val id: Int,
    val name: String,
    @Json(name = "date_column") val dateColumn: String,
    @Json(name = "description_column") val descriptionColumn: String,
    @Json(name = "amount_column") val amountColumn: String,
    @Json(name = "reference_column") val referenceColumn: String? = null,
    @Json(name = "date_format") val dateFormat: String = "YYYY-MM-DD",
    @Json(name = "decimal_separator") val decimalSeparator: String = ".",
    val delimiter: String = ",",
    @Json(name = "invert_amount") val invertAmount: Boolean = false,
    @Json(name = "skip_rows") val skipRows: Int = 0
)


// ─── Personal AI key ─────────────────────────────────────────────────────────

@JsonClass(generateAdapter = true)
data class AiKeyStatusResponse(
    val configured: Boolean,
    val hint: String? = null
)

@JsonClass(generateAdapter = true)
data class AiKeyUpdateRequest(
    @Json(name = "api_key") val apiKey: String
)

@JsonClass(generateAdapter = true)
data class ReceiptUpdateRequest(
    @Json(name = "attachment_type") val attachmentType: String,
    @Json(name = "receipt_date") val receiptDate: String? = null,
    @Json(name = "due_date") val dueDate: String? = null,
    /** Sent as a string so the decimal survives the trip unrounded */
    val amount: String? = null,
    val description: String? = null,
    /** Null leaves the stored value alone; an empty string clears it */
    @Json(name = "payee_account") val payeeAccount: String? = null,
    val kid: String? = null
)

@JsonClass(generateAdapter = true)
data class PlannedTransactionResponse(
    val id: Int,
    @Json(name = "receipt_id") val receiptId: Int? = null,
    val description: String,
    @Json(name = "expected_date") val expectedDate: String,
    val amount: String,
    @Json(name = "suggested_account_id") val suggestedAccountId: Int? = null,
    val status: String
)

@JsonClass(generateAdapter = true)
data class PlannedTransactionPatch(
    @Json(name = "suggested_account_id") val suggestedAccountId: Int?
)

// ─── Bank sync from this device ──────────────────────────────────────────────

@JsonClass(generateAdapter = true)
data class PushConnectionCreateRequest(
    @Json(name = "bank_account_id") val bankAccountId: Int,
    @Json(name = "external_account_id") val externalAccountId: String,
    @Json(name = "external_account_name") val externalAccountName: String? = null,
    @Json(name = "external_bank_id") val externalBankId: String? = null,
    @Json(name = "initial_sync_from_date") val initialSyncFromDate: String? = null
)

@JsonClass(generateAdapter = true)
data class PushDeviceErrorRequest(
    val message: String
)

@JsonClass(generateAdapter = true)
data class PushConnectionResponse(
    val id: Int,
    @Json(name = "bank_account_id") val bankAccountId: Int,
    @Json(name = "bank_account_name") val bankAccountName: String? = null,
    @Json(name = "external_bank_id") val externalBankId: String? = null,
    @Json(name = "external_account_id") val externalAccountId: String,
    @Json(name = "external_account_name") val externalAccountName: String? = null,
    val status: String,
    @Json(name = "connection_error") val connectionError: String? = null,
    @Json(name = "initial_sync_from_date") val initialSyncFromDate: String? = null,
    @Json(name = "last_successful_sync_at") val lastSuccessfulSyncAt: String? = null
)

@JsonClass(generateAdapter = true)
data class PushSyncResponse(
    val status: String,
    @Json(name = "transactions_fetched") val transactionsFetched: Int = 0,
    val imported: Int = 0,
    val duplicates: Int = 0,
    val message: String? = null
)

// ─── AI import ───────────────────────────────────────────────────────────────

@JsonClass(generateAdapter = true)
data class AiImportAccount(
    val number: String,
    val name: String
)

@JsonClass(generateAdapter = true)
data class AiImportMatch(
    @Json(name = "transaction_id") val transactionId: Int,
    val date: String,
    val description: String
)

/** One row the model read. status: new, duplicate, possible, reserved or check. */
@JsonClass(generateAdapter = true)
data class AiImportRow(
    val date: String,
    val description: String,
    val amount: String,
    val direction: String,
    val status: String,
    val match: AiImportMatch? = null,
    // The amount in the row's own currency, e.g. "70.40 EUR", when it showed one
    @Json(name = "foreign_amount") val foreignAmount: String? = null
)

@JsonClass(generateAdapter = true)
data class AiImportPreviewResponse(
    @Json(name = "bank_account_id") val bankAccountId: Int,
    val account: AiImportAccount,
    val notes: String? = null,
    val transactions: List<AiImportRow> = emptyList()
)

@JsonClass(generateAdapter = true)
data class AiImportCommitRow(
    val date: String,
    val description: String,
    val amount: String,
    val direction: String,
    val force: Boolean = false
)

@JsonClass(generateAdapter = true)
data class AiImportCommitRequest(
    @Json(name = "bank_account_id") val bankAccountId: Int,
    val transactions: List<AiImportCommitRow>
)

@JsonClass(generateAdapter = true)
data class AiImportCommitResponse(
    val imported: Int,
    val duplicates: Int
)

@JsonClass(generateAdapter = true)
data class SubscriptionStorage(
    @Json(name = "used_bytes") val usedBytes: Long = 0,
    @Json(name = "limit_bytes") val limitBytes: Long? = null,
    val warning: Boolean = false,
    val full: Boolean = false
)

@JsonClass(generateAdapter = true)
data class SubscriptionPlanDto(
    val tier: String,
    val name: String,
    val description: String? = null,
    @Json(name = "price_monthly") val priceMonthly: Double = 0.0,
    @Json(name = "price_yearly") val priceYearly: Double? = null,
    @Json(name = "max_storage_mb") val maxStorageMb: Int? = null
)

@JsonClass(generateAdapter = true)
data class SubscriptionResponse(
    val tier: String,
    @Json(name = "plan_name") val planName: String,
    @Json(name = "expires_at") val expiresAt: String? = null,
    @Json(name = "is_free_forever") val isFreeForever: Boolean = false,
    val storage: SubscriptionStorage? = null,
    val plans: List<SubscriptionPlanDto> = emptyList()
)

// ─── Market values from broker screenshots ───────────────────────────────────

/** One account the model read off a screenshot, with the ledger account the server suggests. */
@JsonClass(generateAdapter = true)
data class MarketValueRow(
    val provider: String = "",
    val name: String,
    val type: String? = null,
    val value: String,
    @Json(name = "account_id") val accountId: Int? = null,
    /** "remembered", "name" or null */
    val suggestion: String? = null
)

@JsonClass(generateAdapter = true)
data class MarketValueAccount(
    val id: Int,
    val number: String,
    val name: String,
    @Json(name = "book_value") val bookValue: String,
    @Json(name = "last_valued") val lastValued: String? = null
)

@JsonClass(generateAdapter = true)
data class MarketValuePreviewResponse(
    @Json(name = "as_of") val asOf: String,
    val notes: String? = null,
    val rows: List<MarketValueRow> = emptyList(),
    val accounts: List<MarketValueAccount> = emptyList()
)

@JsonClass(generateAdapter = true)
data class MarketValueCommitRow(
    @Json(name = "account_id") val accountId: Int,
    val value: String,
    val provider: String,
    val name: String
)

@JsonClass(generateAdapter = true)
data class MarketValueCommitRequest(
    @Json(name = "as_of") val asOf: String? = null,
    val rows: List<MarketValueCommitRow>
)

/** status: updated, unchanged or error */
@JsonClass(generateAdapter = true)
data class MarketValueResult(
    @Json(name = "account_id") val accountId: Int,
    val status: String,
    val change: String? = null,
    val detail: String? = null
)

@JsonClass(generateAdapter = true)
data class MarketValueCommitResponse(
    @Json(name = "as_of") val asOf: String,
    val results: List<MarketValueResult> = emptyList()
)
