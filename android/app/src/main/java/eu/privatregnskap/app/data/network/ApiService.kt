package eu.privatregnskap.app.data.network

import eu.privatregnskap.app.data.network.dto.SubscriptionResponse
import eu.privatregnskap.app.data.network.dto.PushDeviceErrorRequest
import eu.privatregnskap.app.data.network.dto.PasskeyClientErrorRequest
import eu.privatregnskap.app.data.network.dto.AccountResponse
import eu.privatregnskap.app.data.network.dto.ProjectDrilldownEntry
import eu.privatregnskap.app.data.network.dto.ProjectReportResponse
import eu.privatregnskap.app.data.network.dto.MarketValueCommitRequest
import eu.privatregnskap.app.data.network.dto.MarketValueCommitResponse
import eu.privatregnskap.app.data.network.dto.MarketValuePreviewResponse
import eu.privatregnskap.app.data.network.dto.OneOffRequest
import eu.privatregnskap.app.data.network.dto.ProjectRequest
import eu.privatregnskap.app.data.network.dto.ProjectResponse
import eu.privatregnskap.app.data.network.dto.AiImportCommitRequest
import eu.privatregnskap.app.data.network.dto.AiImportCommitResponse
import eu.privatregnskap.app.data.network.dto.AiImportPreviewResponse
import eu.privatregnskap.app.data.network.dto.AiKeyStatusResponse
import eu.privatregnskap.app.data.network.dto.AiKeyUpdateRequest
import eu.privatregnskap.app.data.network.dto.AttachmentResponse
import eu.privatregnskap.app.data.network.dto.BudgetDrilldownEntry
import eu.privatregnskap.app.data.network.dto.BudgetReportResponse
import eu.privatregnskap.app.data.network.dto.BudgetResponse
import eu.privatregnskap.app.data.network.dto.BankAccountResponse
import eu.privatregnskap.app.data.network.dto.CsvImportResultResponse
import eu.privatregnskap.app.data.network.dto.CsvMappingResponse
import eu.privatregnskap.app.data.network.dto.CsvPreviewResponse
import eu.privatregnskap.app.data.network.dto.ChainRequest
import eu.privatregnskap.app.data.network.dto.ChainSuggestionsResponse
import eu.privatregnskap.app.data.network.dto.ChartTemplateResponse
import eu.privatregnskap.app.data.network.dto.CreateLedgerRequest
import eu.privatregnskap.app.data.network.dto.LedgerMemberResponse
import eu.privatregnskap.app.data.network.dto.LedgerResponse
import eu.privatregnskap.app.data.network.dto.MatchSuggestionResponse
import eu.privatregnskap.app.data.network.dto.PasskeyCredentialResponse
import eu.privatregnskap.app.data.network.dto.PasskeyRegisterBeginRequest
import eu.privatregnskap.app.data.network.dto.PasswordResetRequest
import eu.privatregnskap.app.data.network.dto.PlannedTransactionPatch
import eu.privatregnskap.app.data.network.dto.PlannedTransactionResponse
import eu.privatregnskap.app.data.network.dto.PostingQueueResponse
import eu.privatregnskap.app.data.network.dto.PushConnectionCreateRequest
import eu.privatregnskap.app.data.network.dto.PushConnectionResponse
import eu.privatregnskap.app.data.network.dto.PushSyncResponse
import eu.privatregnskap.app.data.network.dto.ReceiptUpdateRequest
import eu.privatregnskap.app.data.network.dto.SettlementCalculationResponse
import eu.privatregnskap.app.data.network.dto.SettlementSettingsRequest
import eu.privatregnskap.app.data.network.dto.SettlementSettingsResponse
import eu.privatregnskap.app.data.network.dto.TokenResponse
import eu.privatregnskap.app.data.network.dto.TransactionResponse
import eu.privatregnskap.app.data.network.dto.UpdateTransactionRequest
import eu.privatregnskap.app.data.network.dto.UserResponse
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.Field
import retrofit2.http.FormUrlEncoded
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Multipart
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query

interface ApiService {

    // ─── Auth ────────────────────────────────────────────────────────────────

    @FormUrlEncoded
    @POST("auth/login")
    suspend fun login(
        @Field("username") username: String,
        @Field("password") password: String
    ): TokenResponse

    @POST("auth/refresh")
    suspend fun refresh(@Body request: eu.privatregnskap.app.data.network.dto.RefreshRequest): TokenResponse

    @POST("auth/logout")
    suspend fun logout(@Body request: eu.privatregnskap.app.data.network.dto.RefreshRequest)

    @POST("auth/password-reset/request")
    suspend fun requestPasswordReset(@Body request: PasswordResetRequest): Map<String, String>

    @GET("auth/me")
    suspend fun getMe(): UserResponse

    @POST("auth/biometric-token")
    suspend fun createBiometricToken(): eu.privatregnskap.app.data.network.dto.BiometricTokenResponse

    // ─── Passkeys ─────────────────────────────────────────────────────────────

    @POST("auth/passkey/login/begin")
    suspend fun passkeyLoginBegin(@Body body: RequestBody): ResponseBody

    @POST("auth/passkey/client-error")
    suspend fun reportPasskeyError(@Body request: PasskeyClientErrorRequest): retrofit2.Response<Unit>

    @POST("auth/passkey/login/complete")
    suspend fun passkeyLoginComplete(@Body body: RequestBody): TokenResponse

    @POST("auth/passkey/register/begin")
    suspend fun passkeyRegisterBegin(@Body body: PasskeyRegisterBeginRequest): ResponseBody

    @POST("auth/passkey/register/complete")
    suspend fun passkeyRegisterComplete(@Body body: RequestBody): ResponseBody

    @GET("auth/passkey/credentials")
    suspend fun listPasskeyCredentials(): List<PasskeyCredentialResponse>

    @DELETE("auth/passkey/credentials/{id}")
    suspend fun deletePasskeyCredential(@Path("id") id: Int): ResponseBody

    @PATCH("auth/passkey/credentials/{id}/rename")
    suspend fun renamePasskeyCredential(
        @Path("id") id: Int,
        @Query("new_name") newName: String
    ): PasskeyCredentialResponse

    // ─── Ledgers ──────────────────────────────────────────────────────────────

    @GET("ledgers/")
    suspend fun getLedgers(): List<LedgerResponse>

    // ─── Transactions ─────────────────────────────────────────────────────────

    @GET("transactions/")
    suspend fun getTransactions(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Query("skip") skip: Int = 0,
        @Query("limit") limit: Int = 50,
        @Query("q") search: String? = null
    ): List<TransactionResponse>

    @GET("transactions/{id}")
    suspend fun getTransaction(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Path("id") id: Int
    ): TransactionResponse

    @GET("transactions/queue")
    suspend fun getPostingQueue(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Query("skip") skip: Int = 0,
        @Query("limit") limit: Int = 50
    ): PostingQueueResponse

    @POST("transactions/{id}/post")
    suspend fun postTransaction(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Path("id") id: Int
    ): ResponseBody

    @PUT("transactions/{id}")
    suspend fun updateTransaction(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Path("id") id: Int,
        @Body request: UpdateTransactionRequest
    ): TransactionResponse

    @PUT("transactions/{id}/one-off")
    suspend fun setTransactionOneOff(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Path("id") id: Int,
        @Body request: OneOffRequest
    ): TransactionResponse

    @PUT("transactions/{id}/project")
    suspend fun setTransactionProject(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Path("id") id: Int,
        @Body request: ProjectRequest
    ): TransactionResponse

    @GET("projects/")
    suspend fun getProjects(
        @Header("X-Ledger-ID") ledgerId: Int? = null
    ): List<ProjectResponse>

    @GET("projects/report")
    suspend fun getProjectReport(
        @Header("X-Ledger-ID") ledgerId: Int? = null
    ): ProjectReportResponse

    @GET("projects/drilldown")
    suspend fun getProjectDrilldown(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Query("project_id") projectId: Int,
        @Query("account_id") accountId: Int? = null
    ): List<ProjectDrilldownEntry>

    @DELETE("transactions/{id}")
    suspend fun deleteTransaction(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Path("id") id: Int
    ): ResponseBody

    @POST("transactions/chain")
    suspend fun chainTransactions(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Body request: ChainRequest
    ): ResponseBody

    // ─── Accounts ─────────────────────────────────────────────────────────────

    @GET("accounts/")
    suspend fun getAccounts(
        @Header("X-Ledger-ID") ledgerId: Int? = null
    ): List<AccountResponse>

    // ─── Attachments ──────────────────────────────────────────────────────────

    @GET("receipts/")
    suspend fun getAttachments(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Query("status") status: String? = null,
        @Query("q") search: String? = null,
        @Query("transaction_id") transactionId: Int? = null
    ): List<AttachmentResponse>

    @Multipart
    @POST("receipts/upload")
    suspend fun uploadAttachment(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Part file: MultipartBody.Part,
        @Part("attachment_type") attachmentType: RequestBody,
        @Part("receipt_date") receiptDate: RequestBody? = null,
        @Part("due_date") dueDate: RequestBody? = null,
        @Part("amount") amount: RequestBody? = null,
        @Part("description") description: RequestBody? = null
    ): AttachmentResponse

    @PUT("receipts/{id}")
    suspend fun updateAttachment(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Path("id") id: Int,
        @Body request: ReceiptUpdateRequest
    ): AttachmentResponse

    @DELETE("receipts/{id}")
    suspend fun deleteAttachment(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Path("id") id: Int
    ): ResponseBody

    @POST("receipts/{id}/extract")
    suspend fun extractAttachmentAI(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Path("id") id: Int
    ): AttachmentResponse

    @POST("receipts/{id}/match/{transactionId}")
    suspend fun matchAttachment(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Path("id") id: Int,
        @Path("transactionId") transactionId: Int
    ): ResponseBody

    @POST("receipts/{id}/unmatch")
    suspend fun unmatchAttachment(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Path("id") id: Int
    ): ResponseBody

    // ─── Planned transactions (registered invoices) ───────────────────────────

    @GET("planned-transactions/")
    suspend fun getPlannedTransactions(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Query("limit") limit: Int = 500
    ): List<PlannedTransactionResponse>

    @PATCH("planned-transactions/{id}")
    suspend fun updatePlannedTransaction(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Path("id") id: Int,
        @Body request: PlannedTransactionPatch
    ): PlannedTransactionResponse

    @GET("receipts/{id}/suggest-match")
    suspend fun getMatchSuggestions(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Path("id") id: Int
    ): List<MatchSuggestionResponse>

    @Multipart
    @POST("receipts/{id}/rotate")
    suspend fun rotateAttachment(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Path("id") id: Int,
        @Part file: MultipartBody.Part
    ): ResponseBody

    // ─── Budgets ──────────────────────────────────────────────────────────────

    @GET("budgets/")
    suspend fun getBudgets(
        @Header("X-Ledger-ID") ledgerId: Int? = null
    ): List<BudgetResponse>

    @GET("budgets/{id}/report")
    suspend fun getBudgetReport(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Path("id") id: Int
    ): BudgetReportResponse

    @GET("budgets/{id}/drilldown")
    suspend fun getBudgetDrilldown(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Path("id") id: Int,
        @Query("account_id") accountId: Int,
        @Query("month") month: Int? = null
    ): List<BudgetDrilldownEntry>

    // ─── Settlement ───────────────────────────────────────────────────────────

    @GET("settlement/calculation")
    suspend fun getSettlementCalculation(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Query("month") month: String? = null
    ): SettlementCalculationResponse

    @GET("settlement/settings")
    suspend fun getSettlementSettings(
        @Header("X-Ledger-ID") ledgerId: Int? = null
    ): SettlementSettingsResponse

    @PUT("settlement/settings")
    suspend fun updateSettlementSettings(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Body settings: SettlementSettingsRequest
    ): SettlementSettingsResponse

    // ─── Personal AI key ──────────────────────────────────────────────────────

    @GET("auth/me/subscription")
    suspend fun getMySubscription(): SubscriptionResponse

    @GET("auth/me/ai-key")
    suspend fun getAiKeyStatus(): AiKeyStatusResponse

    @PUT("auth/me/ai-key")
    suspend fun setAiKey(@Body body: AiKeyUpdateRequest): AiKeyStatusResponse

    @DELETE("auth/me/ai-key")
    suspend fun deleteAiKey(): AiKeyStatusResponse

    // ─── CSV import ───────────────────────────────────────────────────────────

    @GET("bank-accounts/")
    suspend fun getBankAccounts(
        @Header("X-Ledger-ID") ledgerId: Int? = null
    ): List<BankAccountResponse>

    @Multipart
    @POST("transactions/csv-preview")
    suspend fun csvPreview(
        @Part file: MultipartBody.Part,
        @Part("delimiter") delimiter: RequestBody
    ): CsvPreviewResponse

    @Multipart
    @POST("transactions/import-csv/{bankAccountId}")
    suspend fun importCsv(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Path("bankAccountId") bankAccountId: Int,
        @Part file: MultipartBody.Part,
        @Part("mapping_config") mappingConfig: RequestBody
    ): CsvImportResultResponse

    // ─── AI import ────────────────────────────────────────────────────────────

    @Multipart
    @POST("ai-import/preview")
    suspend fun aiImportPreview(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Part("bank_account_id") bankAccountId: RequestBody,
        @Part("text") text: RequestBody,
        @Part files: List<MultipartBody.Part>
    ): AiImportPreviewResponse

    @POST("ai-import/commit")
    suspend fun aiImportCommit(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Body body: AiImportCommitRequest
    ): AiImportCommitResponse

    // ─── Market values from screenshots ───────────────────────────────────────

    @Multipart
    @POST("market-values/preview")
    suspend fun marketValuePreview(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Part files: List<MultipartBody.Part>
    ): MarketValuePreviewResponse

    @POST("market-values/commit")
    suspend fun marketValueCommit(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Body body: MarketValueCommitRequest
    ): MarketValueCommitResponse

    @GET("csv-mappings/")
    suspend fun getCsvMappings(
        @Header("X-Ledger-ID") ledgerId: Int? = null
    ): List<CsvMappingResponse>

    @GET("chart-templates/")
    suspend fun getChartTemplates(): List<ChartTemplateResponse>

    @POST("ledgers/")
    suspend fun createLedger(@Body ledger: CreateLedgerRequest): LedgerResponse

    @POST("ledgers/{ledgerId}/switch")
    suspend fun switchLedger(
        @Path("ledgerId") ledgerId: Int
    ): ResponseBody

    @GET("ledgers/{ledgerId}/members")
    suspend fun getLedgerMembers(
        @Path("ledgerId") ledgerId: Int
    ): List<LedgerMemberResponse>

    // ─── Chain suggestions ────────────────────────────────────────────────────

    @GET("transactions/chain-suggestions")
    suspend fun getChainSuggestions(
        @Header("X-Ledger-ID") ledgerId: Int? = null
    ): ChainSuggestionsResponse

    // ─── Bank sync from this device ───────────────────────────────────────────

    @GET("bank-connections/push")
    suspend fun getPushConnections(
        @Header("X-Ledger-ID") ledgerId: Int? = null
    ): List<PushConnectionResponse>

    @POST("bank-connections/push")
    suspend fun createPushConnection(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Body request: PushConnectionCreateRequest
    ): PushConnectionResponse

    // The body is built by hand: each transaction carries the bank's own
    // record along, and that has no fixed shape to generate an adapter for
    @POST("bank-connections/{id}/transactions")
    suspend fun uploadBankTransactions(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Path("id") id: Int,
        @Body body: RequestBody
    ): PushSyncResponse

    /** A sync on this device that failed before it could upload */
    @POST("bank-connections/{id}/device-error")
    suspend fun reportBankDeviceError(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Path("id") id: Int,
        @Body request: PushDeviceErrorRequest
    ): PushConnectionResponse

    @DELETE("bank-connections/{id}")
    suspend fun disconnectBankConnection(
        @Header("X-Ledger-ID") ledgerId: Int? = null,
        @Path("id") id: Int
    ): ResponseBody
}
