package eu.privatregnskap.app.data.repository

import eu.privatregnskap.app.data.network.ApiService
import eu.privatregnskap.app.data.network.dto.OneOffRequest
import eu.privatregnskap.app.data.network.dto.ProjectRequest
import eu.privatregnskap.app.data.network.dto.ProjectResponse
import eu.privatregnskap.app.data.network.dto.TransactionResponse
import javax.inject.Inject
import javax.inject.Singleton

interface TransactionRepository {
    suspend fun getTransactions(
        ledgerId: Int? = null,
        skip: Int = 0,
        limit: Int = 50,
        search: String? = null
    ): Result<List<TransactionResponse>>

    suspend fun getTransaction(id: Int, ledgerId: Int? = null): Result<TransactionResponse>

    suspend fun setOneOff(id: Int, isOneOff: Boolean, ledgerId: Int? = null): Result<TransactionResponse>

    suspend fun setProject(id: Int, projectId: Int?, ledgerId: Int? = null): Result<TransactionResponse>

    suspend fun getProjects(ledgerId: Int? = null): Result<List<ProjectResponse>>
}

@Singleton
class TransactionRepositoryImpl @Inject constructor(
    private val apiService: ApiService
) : TransactionRepository {

    override suspend fun getTransactions(
        ledgerId: Int?,
        skip: Int,
        limit: Int,
        search: String?
    ): Result<List<TransactionResponse>> {
        return try {
            val transactions = apiService.getTransactions(
                ledgerId = ledgerId,
                skip = skip,
                limit = limit,
                search = search?.ifBlank { null }
            )
            Result.success(transactions)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun getTransaction(id: Int, ledgerId: Int?): Result<TransactionResponse> {
        return try {
            Result.success(apiService.getTransaction(ledgerId = ledgerId, id = id))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun setOneOff(id: Int, isOneOff: Boolean, ledgerId: Int?): Result<TransactionResponse> {
        return try {
            Result.success(
                apiService.setTransactionOneOff(ledgerId = ledgerId, id = id, request = OneOffRequest(isOneOff))
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun setProject(id: Int, projectId: Int?, ledgerId: Int?): Result<TransactionResponse> {
        return try {
            Result.success(
                apiService.setTransactionProject(ledgerId = ledgerId, id = id, request = ProjectRequest(projectId))
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun getProjects(ledgerId: Int?): Result<List<ProjectResponse>> {
        return try {
            Result.success(apiService.getProjects(ledgerId = ledgerId))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
