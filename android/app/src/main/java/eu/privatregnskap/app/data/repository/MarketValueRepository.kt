package eu.privatregnskap.app.data.repository

import eu.privatregnskap.app.data.network.ApiService
import eu.privatregnskap.app.data.network.dto.MarketValueCommitRequest
import eu.privatregnskap.app.data.network.dto.MarketValueCommitResponse
import eu.privatregnskap.app.data.network.dto.MarketValueCommitRow
import eu.privatregnskap.app.data.network.dto.MarketValuePreviewResponse
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import retrofit2.HttpException
import javax.inject.Inject
import javax.inject.Singleton

interface MarketValueRepository {
    /** Whether AI runs for this user at all: Premium, or a key of their own */
    suspend fun aiAvailable(): Boolean

    suspend fun preview(ledgerId: Int?, screenshots: List<Screenshot>): Result<MarketValuePreviewResponse>

    suspend fun commit(
        ledgerId: Int?,
        asOf: String?,
        rows: List<MarketValueCommitRow>
    ): Result<MarketValueCommitResponse>
}

@Singleton
class MarketValueRepositoryImpl @Inject constructor(
    private val apiService: ApiService
) : MarketValueRepository {

    override suspend fun aiAvailable(): Boolean {
        val premium = runCatching { apiService.getMySubscription().tier == "PREMIUM" }.getOrDefault(false)
        if (premium) return true
        return runCatching { apiService.getAiKeyStatus().configured }.getOrDefault(false)
    }

    override suspend fun preview(
        ledgerId: Int?,
        screenshots: List<Screenshot>
    ): Result<MarketValuePreviewResponse> = runCatching {
        val parts = screenshots.map { shot ->
            MultipartBody.Part.createFormData(
                "files", shot.name, shot.bytes.toRequestBody(shot.mimeType.toMediaType())
            )
        }
        apiService.marketValuePreview(ledgerId = ledgerId, files = parts)
    }.withDetail()

    override suspend fun commit(
        ledgerId: Int?,
        asOf: String?,
        rows: List<MarketValueCommitRow>
    ): Result<MarketValueCommitResponse> = runCatching {
        apiService.marketValueCommit(ledgerId, MarketValueCommitRequest(asOf, rows))
    }.withDetail()

    /** The server's own Norwegian explanation beats "HTTP 403" */
    private fun <T> Result<T>.withDetail(): Result<T> = recoverCatching { e ->
        if (e is HttpException) {
            val detail = runCatching {
                e.response()?.errorBody()?.string()?.let { JSONObject(it).optString("detail") }
            }.getOrNull()
            if (!detail.isNullOrBlank()) throw Exception(detail)
        }
        throw e
    }
}
