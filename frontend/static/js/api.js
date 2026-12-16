const API_BASE = '/api';

class API {
    constructor() {
        this.token = localStorage.getItem('token');
        this.refreshToken = localStorage.getItem('refreshToken');
        this.currentLedgerId = localStorage.getItem('currentLedgerId');
        this.tokenRefreshInterval = null;

        // Start token refresh if we have a token
        if (this.token) {
            this.startTokenRefresh();
        }
    }

    get baseURL() {
        return API_BASE;
    }

    setToken(token, refreshToken = null) {
        this.token = token;
        localStorage.setItem('token', token);
        if (refreshToken) {
            this.refreshToken = refreshToken;
            localStorage.setItem('refreshToken', refreshToken);
        }
        this.startTokenRefresh();
    }

    clearToken() {
        this.token = null;
        this.refreshToken = null;
        localStorage.removeItem('token');
        localStorage.removeItem('refreshToken');
        this.stopTokenRefresh();
    }

    startTokenRefresh() {
        this.stopTokenRefresh();
        // Refresh access token every 50 minutes (expires after 60 min)
        this.tokenRefreshInterval = setInterval(() => {
            this.doRefreshToken().catch(err => {
                console.error('Token refresh failed:', err);
            });
        }, 50 * 60 * 1000);
    }

    stopTokenRefresh() {
        if (this.tokenRefreshInterval) {
            clearInterval(this.tokenRefreshInterval);
            this.tokenRefreshInterval = null;
        }
    }

    async doRefreshToken() {
        if (!this.refreshToken) return false;
        try {
            const response = await fetch(`${API_BASE}/auth/refresh`, {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ refresh_token: this.refreshToken })
            });
            if (response.ok) {
                const data = await response.json();
                this.setToken(data.access_token, data.refresh_token || this.refreshToken);
                return true;
            }
            return false;
        } catch (error) {
            console.error('Token refresh error:', error);
            return false;
        }
    }

    setCurrentLedger(ledgerId) {
        this.currentLedgerId = ledgerId;
        localStorage.setItem('currentLedgerId', ledgerId);
    }

    getCurrentLedger() {
        return this.currentLedgerId;
    }

    clearCurrentLedger() {
        this.currentLedgerId = null;
        localStorage.removeItem('currentLedgerId');
    }

    async request(endpoint, options = {}) {
        const headers = {
            'Content-Type': 'application/json',
            ...options.headers,
        };

        // Add auth token to all requests except login/register endpoints
        const isLoginOrRegister = endpoint.includes('/auth/login') || endpoint.includes('/auth/register');
        if (this.token && !isLoginOrRegister) {
            headers['Authorization'] = `Bearer ${this.token}`;
        }

        // Add ledger context to all requests (except auth and ledger list/create)
        if (this.currentLedgerId &&
            !endpoint.includes('/auth/') &&
            !endpoint.match(/^\/ledgers\/?$/)) {
            headers['X-Ledger-ID'] = this.currentLedgerId;
        }

        const config = {
            ...options,
            headers,
        };

        let response = await fetch(`${API_BASE}${endpoint}`, config);

        if (response.status === 401 && !endpoint.includes('/auth/refresh')) {
            const refreshed = await this.doRefreshToken();
            if (refreshed) {
                headers['Authorization'] = `Bearer ${this.token}`;
                response = await fetch(`${API_BASE}${endpoint}`, { ...config, headers });
            }
            if (!refreshed || response.status === 401) {
                this.clearToken();
                window.location.reload();
                throw new Error('Unauthorized');
            }
        }

        if (!response.ok) {
            const error = await response.json();
            throw new Error(error.detail || 'Request failed');
        }

        return response.json();
    }

    async get(endpoint) {
        return this.request(endpoint);
    }

    async post(endpoint, data) {
        return this.request(endpoint, {
            method: 'POST',
            body: JSON.stringify(data),
        });
    }

    async put(endpoint, data) {
        return this.request(endpoint, {
            method: 'PUT',
            body: JSON.stringify(data),
        });
    }

    async delete(endpoint) {
        return this.request(endpoint, {
            method: 'DELETE',
        });
    }

    async patch(endpoint, data) {
        return this.request(endpoint, {
            method: 'PATCH',
            body: JSON.stringify(data),
        });
    }

    async login(email, password) {
        const formData = new URLSearchParams();
        formData.append('username', email);
        formData.append('password', password);

        const response = await fetch(`${API_BASE}/auth/login`, {
            method: 'POST',
            headers: {
                'Content-Type': 'application/x-www-form-urlencoded',
            },
            body: formData,
        });

        if (!response.ok) {
            throw new Error('Login failed');
        }

        const data = await response.json();
        this.setToken(data.access_token, data.refresh_token);
        return data;
    }

    async register(fullName, email, password) {
        return this.post('/auth/register', {
            full_name: fullName,
            email,
            password,
        });
    }

    async getMySubscription() {
        return this.get('/auth/me/subscription');
    }

    async downloadFile(endpoint) {
        const response = await fetch(`${API_BASE}${endpoint}`, {
            headers: {
                'Authorization': `Bearer ${this.token}`,
                'X-Ledger-ID': this.currentLedgerId
            }
        });

        if (response.status === 401) {
            this.clearToken();
            window.location.reload();
            throw new Error('Unauthorized');
        }

        if (!response.ok) {
            const error = await response.json();
            throw new Error(error.detail || 'Eksport feilet');
        }

        const blob = await response.blob();
        const url = window.URL.createObjectURL(blob);
        const a = document.createElement('a');
        a.href = url;
        a.download = response.headers.get('Content-Disposition')?.match(/filename="(.+)"/)?.[1] || 'eksport';
        document.body.appendChild(a);
        a.click();
        a.remove();
        window.URL.revokeObjectURL(url);
    }

    async getAccounts(accountType = null, showHidden = false) {
        const params = new URLSearchParams();
        if (accountType) params.append('account_type', accountType);
        if (showHidden) params.append('show_hidden', 'true');
        const queryString = params.toString();
        return this.get(`/accounts/${queryString ? '?' + queryString : ''}`);
    }

    async createAccount(data) {
        return this.post('/accounts/', data);
    }

    async updateAccount(id, data) {
        return this.put(`/accounts/${id}`, data);
    }

    async deleteAccount(id) {
        return this.delete(`/accounts/${id}`);
    }

    async toggleAccountVisibility(id) {
        return this.post(`/accounts/${id}/toggle-visibility`, {});
    }

    async setMarketValue(id, value, asOf) {
        return this.put(`/accounts/${id}/market-value`, { value, as_of: asOf });
    }

    async getMarketValues(id) {
        return this.get(`/accounts/${id}/market-values`);
    }

    async getBankAccounts() {
        return this.get('/bank-accounts/');
    }

    async createBankAccount(data) {
        return this.post('/bank-accounts/', data);
    }

    async getBankAccount(id) {
        return this.get(`/bank-accounts/${id}`);
    }

    async updateBankAccount(id, data) {
        return this.put(`/bank-accounts/${id}`, data);
    }

    async deleteBankAccount(id) {
        return this.delete(`/bank-accounts/${id}`);
    }

    async getTransactions(filters = {}) {
        const params = new URLSearchParams(filters).toString();
        return this.get(`/transactions/?${params}`);
    }

    async createTransaction(data) {
        return this.post('/transactions/', data);
    }

    async updateTransaction(id, data) {
        return this.put(`/transactions/${id}`, data);
    }

    async setTransactionOneOff(id, isOneOff) {
        return this.put(`/transactions/${id}/one-off`, { is_one_off: isOneOff });
    }

    async setTransactionProject(id, projectId) {
        return this.put(`/transactions/${id}/project`, { project_id: projectId });
    }

    async getProjects() {
        return this.get('/projects/');
    }

    async createProject(data) {
        return this.post('/projects/', data);
    }

    async updateProject(id, data) {
        return this.put(`/projects/${id}`, data);
    }

    async deleteProject(id) {
        return this.delete(`/projects/${id}`);
    }

    async getProjectTypes() {
        return this.get('/projects/types');
    }

    async createProjectType(name) {
        return this.post('/projects/types', { name });
    }

    async updateProjectType(id, name) {
        return this.put(`/projects/types/${id}`, { name });
    }

    async deleteProjectType(id) {
        return this.delete(`/projects/types/${id}`);
    }

    async getProjectDrilldown(params = {}) {
        const query = new URLSearchParams(params).toString();
        return this.get(`/projects/drilldown?${query}`);
    }

    async getProjectReport(params = {}) {
        const query = new URLSearchParams(params).toString();
        return this.get(`/projects/report${query ? '?' + query : ''}`);
    }

    async deleteTransaction(id) {
        return this.delete(`/transactions/${id}`);
    }

    async getPostingQueue(skip = 0, limit = 50) {
        return this.get(`/transactions/queue?skip=${skip}&limit=${limit}`);
    }

    async getAspsps(country = null) {
        const params = country ? `?country=${country}` : '';
        return this.get(`/bank-connections/aspsps${params}`);
    }

    async getChainSuggestions() {
        return this.get('/transactions/chain-suggestions');
    }

    async chainTransactions(primaryId, secondaryId, autoPost = false) {
        return this.post('/transactions/chain', {
            primary_transaction_id: primaryId,
            secondary_transaction_id: secondaryId,
            auto_post: autoPost
        });
    }

    async postTransaction(id) {
        return this.post(`/transactions/${id}/post`, {});
    }

    async reconcileTransaction(id) {
        return this.post(`/transactions/${id}/reconcile`, {});
    }

    async postAllDrafts() {
        return this.post('/transactions/queue/post-all', {});
    }

    async reverseTransaction(id) {
        return this.post(`/transactions/${id}/reverse`, {});
    }

    async previewCSV(file, delimiter = ',') {
        const formData = new FormData();
        formData.append('file', file);
        formData.append('delimiter', delimiter);

        const headers = {
            'Authorization': `Bearer ${this.token}`,
        };

        // Add ledger context
        if (this.currentLedgerId) {
            headers['X-Ledger-ID'] = this.currentLedgerId;
        }

        const response = await fetch(`${API_BASE}/transactions/csv-preview`, {
            method: 'POST',
            headers: headers,
            body: formData,
        });

        if (!response.ok) {
            throw new Error('CSV preview failed');
        }

        return response.json();
    }

    async importCSV(bankAccountId, file, mappingConfig, csvMappingId = null) {
        const formData = new FormData();
        formData.append('file', file);
        formData.append('mapping_config', JSON.stringify(mappingConfig));
        if (csvMappingId) {
            formData.append('csv_mapping_id', csvMappingId);
        }

        const headers = {
            'Authorization': `Bearer ${this.token}`,
        };

        // Add ledger context
        if (this.currentLedgerId) {
            headers['X-Ledger-ID'] = this.currentLedgerId;
        }

        const response = await fetch(`${API_BASE}/transactions/import-csv/${bankAccountId}`, {
            method: 'POST',
            headers: headers,
            body: formData,
        });

        if (!response.ok) {
            throw new Error('Import failed');
        }

        return response.json();
    }

    async aiImportPreview(bankAccountId, text, files) {
        const formData = new FormData();
        formData.append('bank_account_id', bankAccountId);
        formData.append('text', text || '');
        for (const file of files) {
            formData.append('files', file, file.name || 'skjermbilde.png');
        }

        const headers = { 'Authorization': `Bearer ${this.token}` };
        if (this.currentLedgerId) {
            headers['X-Ledger-ID'] = this.currentLedgerId;
        }

        const response = await fetch(`${API_BASE}/ai-import/preview`, {
            method: 'POST',
            headers: headers,
            body: formData,
        });

        if (!response.ok) {
            let detail = 'Tolkningen feilet';
            try { detail = (await response.json()).detail || detail; } catch (e) { /* not JSON */ }
            throw new Error(detail);
        }

        return response.json();
    }

    async aiImportCommit(bankAccountId, transactions) {
        return this.post('/ai-import/commit', { bank_account_id: bankAccountId, transactions });
    }

    async getCSVMappings() {
        return this.get('/csv-mappings/');
    }

    async createCSVMapping(data) {
        return this.post('/csv-mappings/', data);
    }

    async deleteCSVMapping(id) {
        return this.delete(`/csv-mappings/${id}`);
    }

    async getCategories() {
        return this.get('/categories/');
    }

    async createCategory(data) {
        return this.post('/categories/', data);
    }

    async getBudgets() {
        return this.get('/budgets/');
    }

    async createBudget(data) {
        return this.post('/budgets/', data);
    }

    async getBudget(id) {
        return this.get(`/budgets/${id}`);
    }

    async setBudgetLines(budgetId, lines) {
        return this.post(`/budgets/${budgetId}/lines`, lines);
    }

    async getBudgetReport(budgetId) {
        return this.get(`/budgets/${budgetId}/report`);
    }

    async deleteBudget(id) {
        return this.delete(`/budgets/${id}`)
    }

    async getBudgetDrilldown(budgetId, accountId, month = null) {
        let params = `?account_id=${accountId}`;
        if (month) params += `&month=${month}`;
        return this.get(`/budgets/${budgetId}/drilldown${params}`);
    }

    async setBudgetAccountFilters(budgetId, accountIds) {
        return this.put(`/budgets/${budgetId}/account-filters`, { account_ids: accountIds });
    }

    async copyBudget(budgetId, data) {
        return this.post(`/budgets/${budgetId}/copy`, data);
    }

    async getBalanceSheet(asOfDate = null) {
        const params = asOfDate ? `?as_of_date=${asOfDate}` : '';
        return this.get(`/reports/balance-sheet${params}`);
    }

    async getIncomeStatement(startDate, endDate) {
        return this.get(`/reports/income-statement?start_date=${startDate}&end_date=${endDate}`);
    }

    // Ledger methods
    async getLedgers() {
        return this.get('/ledgers/');
    }

    async getChartTemplates() {
        return this.get('/chart-templates/');
    }

    async createLedger(name, chartTemplateId = null, bankAccounts = null) {
        const body = { name };
        if (chartTemplateId) body.chart_template_id = chartTemplateId;
        if (bankAccounts && bankAccounts.length > 0) body.bank_accounts = bankAccounts;
        return this.post('/ledgers/', body);
    }

    async getLedger(id) {
        return this.get(`/ledgers/${id}`);
    }

    async updateLedger(id, name) {
        return this.put(`/ledgers/${id}`, { name });
    }

    async deleteLedger(id) {
        return this.delete(`/ledgers/${id}`);
    }

    async switchLedger(ledgerId) {
        return this.post(`/ledgers/${ledgerId}/switch`, {});
    }

    async getLedgerMembers(ledgerId) {
        return this.get(`/ledgers/${ledgerId}/members`);
    }

    async inviteMember(ledgerId, email, role) {
        return this.post(`/ledgers/${ledgerId}/members`, { email, role });
    }

    async updateMemberRole(ledgerId, userId, role) {
        return this.put(`/ledgers/${ledgerId}/members/${userId}`, { role });
    }

    async removeMember(ledgerId, userId) {
        return this.delete(`/ledgers/${ledgerId}/members/${userId}`);
    }

    async leaveLedger(ledgerId) {
        return this.post(`/ledgers/${ledgerId}/leave`, {});
    }

    // Receipts
    async uploadReceipt(file, receiptData = {}) {
        const formData = new FormData();
        formData.append('file', file);

        if (receiptData.attachment_type) {
            formData.append('attachment_type', receiptData.attachment_type);
        }
        if (receiptData.receipt_date) {
            formData.append('receipt_date', receiptData.receipt_date);
        }
        if (receiptData.due_date) {
            formData.append('due_date', receiptData.due_date);
        }
        if (receiptData.amount) {
            formData.append('amount', receiptData.amount);
        }
        if (receiptData.description) {
            formData.append('description', receiptData.description);
        }

        const headers = {
            'Authorization': `Bearer ${this.token}`,
            'X-Ledger-ID': this.currentLedgerId
        };

        const response = await fetch(`${this.baseURL}/receipts/upload`, {
            method: 'POST',
            headers,
            body: formData
        });

        if (!response.ok) {
            const error = await response.json();
            throw new Error(error.detail || 'Failed to upload receipt');
        }

        return response.json();
    }

    async getReceipts(status = null) {
        const params = status ? `?status=${status}` : '';
        return this.get(`/receipts/${params}`);
    }

    async getReceipt(id) {
        return this.get(`/receipts/${id}`);
    }

    getReceiptImage(id) {
        return `${API_BASE}/receipts/${id}/image?token=${this.token}&ledger=${this.currentLedgerId}`;
    }

    async matchReceipt(receiptId, transactionId) {
        return this.post(`/receipts/${receiptId}/match/${transactionId}`, {});
    }

    async unmatchReceipt(receiptId) {
        return this.post(`/receipts/${receiptId}/unmatch`, {});
    }

    async updateReceipt(id, data) {
        return this.put(`/receipts/${id}`, data);
    }

    async deleteReceipt(id) {
        return this.delete(`/receipts/${id}`);
    }

    async extractReceiptAI(id) {
        return this.post(`/receipts/${id}/extract`, {});
    }

    async getMatchSuggestions(id) {
        return this.get(`/receipts/${id}/suggest-match`);
    }

    // Personal AI key
    async getAiKeyStatus() {
        return this.get('/auth/me/ai-key');
    }

    async setAiKey(apiKey) {
        return this.put('/auth/me/ai-key', { api_key: apiKey });
    }

    async deleteAiKey() {
        return this.delete('/auth/me/ai-key');
    }

    // Planned transactions
    async getPlannedTransactions(params = {}) {
        const query = new URLSearchParams(params).toString();
        return this.get(`/planned-transactions/${query ? '?' + query : ''}`);
    }

    async updatePlannedTransaction(id, data) {
        return this.patch(`/planned-transactions/${id}`, data);
    }

    async cancelPlannedTransaction(id) {
        return this.post(`/planned-transactions/${id}/cancel`, {});
    }

    async reopenPlannedTransaction(id) {
        return this.post(`/planned-transactions/${id}/reopen`, {});
    }

    // Settlement
    async getSettlementSettings() {
        return this.get('/settlement/settings');
    }

    async updateSettlementSettings(data) {
        return this.put('/settlement/settings', data);
    }

    async getSettlementCalculation(month = null) {
        return this.get(`/settlement/calculation${month ? '?month=' + month : ''}`);
    }

    // FIRE
    async getFireSettings() {
        return this.get('/fire/settings');
    }

    async updateFireSettings(data) {
        return this.put('/fire/settings', data);
    }

    async createFireObligation(data) {
        return this.post('/fire/obligations', data);
    }

    async updateFireObligation(id, data) {
        return this.put(`/fire/obligations/${id}`, data);
    }

    async deleteFireObligation(id) {
        return this.delete(`/fire/obligations/${id}`);
    }

    async getFireCostAccounts() {
        return this.get('/fire/cost-accounts');
    }

    async createFireIncomeStream(data) {
        return this.post('/fire/income-streams', data);
    }

    async updateFireIncomeStream(id, data) {
        return this.put(`/fire/income-streams/${id}`, data);
    }

    async deleteFireIncomeStream(id) {
        return this.delete(`/fire/income-streams/${id}`);
    }

    async getFireProjection(retirementDate = null) {
        const q = retirementDate ? `?retirement_date=${retirementDate}` : '';
        return this.get(`/fire/projection${q}`);
    }

    async getFireMonteCarlo(retirementDate = null, successPercent = null) {
        const params = new URLSearchParams();
        if (retirementDate) params.set('retirement_date', retirementDate);
        if (successPercent) params.set('success_percent', successPercent);
        const q = params.toString();
        return this.get(`/fire/monte-carlo${q ? `?${q}` : ''}`);
    }
}

export default new API();
