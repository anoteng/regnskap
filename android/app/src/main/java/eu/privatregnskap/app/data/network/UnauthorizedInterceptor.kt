package eu.privatregnskap.app.data.network

import com.squareup.moshi.Moshi
import eu.privatregnskap.app.BuildConfig
import eu.privatregnskap.app.data.repository.TokenRepository
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import javax.inject.Inject

// On 401: attempts token refresh before clearing tokens and forcing logout
class UnauthorizedInterceptor @Inject constructor(
    private val tokenRepository: TokenRepository
) : Interceptor {

    // Bare client with no interceptors — used only for the refresh call
    private val refreshClient by lazy { OkHttpClient() }

    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()
        val response = chain.proceed(originalRequest)

        if (response.code != 401) return response

        // Don't retry the refresh endpoint itself
        if (originalRequest.url.encodedPath.contains("/auth/refresh")) {
            tokenRepository.clearTokens()
            return response
        }

        val refreshToken = tokenRepository.getRefreshToken()
        if (refreshToken == null) {
            tokenRepository.clearTokens()
            return response
        }

        // One refresh at a time: the app starts several calls at once, and each
        // got its own 401 and its own refresh. A request that waited here finds
        // the token the first one fetched and reuses it.
        val sentToken = originalRequest.header("Authorization")?.removePrefix("Bearer ")
        val newAccessToken = synchronized(this) {
            val current = tokenRepository.getAccessToken()
            if (current != null && current != sentToken) {
                RefreshResult.Ok(current)
            } else {
                tryRefresh(refreshToken)
            }
        }

        val token = when (newAccessToken) {
            is RefreshResult.Ok -> newAccessToken.token
            // The server said no: the session is over
            RefreshResult.Rejected -> {
                tokenRepository.clearTokens()
                return response
            }
            // No network, a timeout or a server error: keep the session and
            // let the caller see the 401; the next request tries again
            RefreshResult.Failed -> return response
        }
        tokenRepository.saveAccessToken(token)
        response.close()

        // Retry original request with new token
        val retryRequest = originalRequest.newBuilder()
            .header("Authorization", "Bearer $token")
            .build()
        return chain.proceed(retryRequest)
    }

    private sealed interface RefreshResult {
        data class Ok(val token: String) : RefreshResult
        object Rejected : RefreshResult
        object Failed : RefreshResult
    }

    private fun tryRefresh(refreshToken: String): RefreshResult {
        return try {
            val body = JSONObject().apply { put("refresh_token", refreshToken) }
                .toString()
                .toRequestBody("application/json".toMediaType())

            val request = Request.Builder()
                .url("${BuildConfig.BASE_URL}auth/refresh")
                .post(body)
                .build()

            refreshClient.newCall(request).execute().use { resp ->
                when {
                    resp.code == 401 || resp.code == 403 -> RefreshResult.Rejected
                    !resp.isSuccessful -> RefreshResult.Failed
                    else -> {
                        val json = JSONObject(resp.body?.string() ?: return RefreshResult.Failed)
                        json.optString("access_token").takeIf { it.isNotEmpty() }
                            ?.let { RefreshResult.Ok(it) } ?: RefreshResult.Failed
                    }
                }
            }
        } catch (e: Exception) {
            RefreshResult.Failed
        }
    }
}
