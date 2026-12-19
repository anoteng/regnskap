package eu.privatregnskap.app.data.repository

import eu.privatregnskap.app.data.network.ApiService
import eu.privatregnskap.app.data.network.dto.BudgetDrilldownEntry
import eu.privatregnskap.app.data.network.dto.BudgetReportResponse
import eu.privatregnskap.app.data.network.dto.BudgetResponse
import eu.privatregnskap.app.data.network.dto.ProjectDrilldownEntry
import eu.privatregnskap.app.data.network.dto.ProjectReportResponse
import javax.inject.Inject
import javax.inject.Singleton

interface BudgetRepository {
    suspend fun getBudgets(ledgerId: Int?): Result<List<BudgetResponse>>
    suspend fun getBudgetReport(ledgerId: Int?, budgetId: Int): Result<BudgetReportResponse>
    suspend fun getDrilldown(ledgerId: Int?, budgetId: Int, accountId: Int, month: Int?): Result<List<BudgetDrilldownEntry>>
    suspend fun getProjectReport(ledgerId: Int?): Result<ProjectReportResponse>
    suspend fun getProjectDrilldown(ledgerId: Int?, projectId: Int, accountId: Int?): Result<List<ProjectDrilldownEntry>>
}

@Singleton
class BudgetRepositoryImpl @Inject constructor(
    private val apiService: ApiService
) : BudgetRepository {

    override suspend fun getBudgets(ledgerId: Int?): Result<List<BudgetResponse>> =
        runCatching { apiService.getBudgets(ledgerId) }

    override suspend fun getBudgetReport(ledgerId: Int?, budgetId: Int): Result<BudgetReportResponse> =
        runCatching { apiService.getBudgetReport(ledgerId, budgetId) }

    override suspend fun getDrilldown(ledgerId: Int?, budgetId: Int, accountId: Int, month: Int?): Result<List<BudgetDrilldownEntry>> =
        runCatching { apiService.getBudgetDrilldown(ledgerId, budgetId, accountId, month) }

    override suspend fun getProjectReport(ledgerId: Int?): Result<ProjectReportResponse> =
        runCatching { apiService.getProjectReport(ledgerId) }

    override suspend fun getProjectDrilldown(ledgerId: Int?, projectId: Int, accountId: Int?): Result<List<ProjectDrilldownEntry>> =
        runCatching { apiService.getProjectDrilldown(ledgerId, projectId, accountId) }
}
