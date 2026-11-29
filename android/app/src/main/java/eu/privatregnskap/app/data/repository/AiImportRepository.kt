package eu.privatregnskap.app.data.repository

import eu.privatregnskap.app.data.network.ApiService
import eu.privatregnskap.app.data.network.dto.AiImportCommitRequest
import eu.privatregnskap.app.data.network.dto.AiImportCommitResponse
import eu.privatregnskap.app.data.network.dto.AiImportCommitRow
import eu.privatregnskap.app.data.network.dto.AiImportPreviewResponse
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import retrofit2.HttpException
import javax.inject.Inject
import javax.inject.Singleton

/** A screenshot picked on the phone, read into memory before upload. */
class Screenshot(val name: String, val mimeType: String, val bytes: ByteArray)

interface AiImportRepository {
    suspend fun preview(
        ledgerId: Int?,
        bankAccountId: Int,
        text: String,
        screenshots: List<Screenshot>
    ): Result<AiImportPreviewResponse>

    suspend fun commit(
        ledgerId: Int?,
        bankAccountId: Int,
        rows: List<AiImportCommitRow>
    ): Result<AiImportCommitResponse>
}

@Singleton
class AiImportRepositoryImpl @Inject constructor(
    private val apiService: ApiService
) : AiImportRepository {

    override suspend fun preview(
        ledgerId: Int?,
        bankAccountId: Int,
        text: String,
        screenshots: List<Screenshot>
    ): Result<AiImportPreviewResponse> = runCatching {
        val parts = screenshots.map { shot ->
            MultipartBody.Part.createFormData(
                "files", shot.name, shot.bytes.toRequestBody(shot.mimeType.toMediaType())
            )
        }
        apiService.aiImportPreview(
            ledgerId = ledgerId,
            bankAccountId = bankAccountId.toString().toRequestBody(TEXT_MEDIA_TYPE),
            text = text.toRequestBody(TEXT_MEDIA_TYPE),
            files = parts
        )
    }.withDetail()

    override suspend fun commit(
        ledgerId: Int?,
        bankAccountId: Int,
        rows: List<AiImportCommitRow>
    ): Result<AiImportCommitResponse> = runCatching {
        apiService.aiImportCommit(ledgerId, AiImportCommitRequest(bankAccountId, rows))
    }.withDetail()

    /**
     * The server says why in {"detail": "..."}, in Norwegian -- "requires
     * Premium or your own AI key" is worth more than "HTTP 403".
     */
    private fun <T> Result<T>.withDetail(): Result<T> = recoverCatching { e ->
        if (e is HttpException) {
            val detail = runCatching {
                e.response()?.errorBody()?.string()?.let { JSONObject(it).optString("detail") }
            }.getOrNull()
            if (!detail.isNullOrBlank()) throw Exception(detail)
        }
        throw e
    }

    private companion object {
        val TEXT_MEDIA_TYPE = "text/plain".toMediaType()
    }
}
