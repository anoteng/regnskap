import api from './api.js?v=43';
import { formatCurrency, formatDate, showModal, closeModal, showError, showSuccess } from './utils.js?v=43';

function escapeHtml(text) {
    const div = document.createElement('div');
    div.textContent = text ?? '';
    return div.innerHTML;
}

// ----------------------------------------------------------------------
// Shared helpers: the project list is small, so it is fetched once per
// view load and reused for badges and dropdowns
// ----------------------------------------------------------------------

let projectCache = [];

export async function loadProjects() {
    try {
        projectCache = await api.getProjects();
    } catch (e) {
        console.error('Could not load projects:', e);
        projectCache = [];
    }
    return projectCache;
}

export function projectById(id) {
    return projectCache.find(p => p.id === id);
}

export function projectBadge(projectId) {
    if (!projectId) return '';
    const project = projectById(projectId);
    const name = project ? project.name : 'Prosjekt';
    const title = project ? `${project.project_type_name}` : '';
    return ` <span class="project-badge" title="${escapeHtml(title)}">${escapeHtml(name)}</span>`;
}

/** Options for a project dropdown: "Ingen" first, open projects, and the
 *  current one even if it has been closed since */
export function projectOptions(selectedId = null) {
    const visible = projectCache.filter(p => !p.is_closed || p.id === selectedId);
    return `<option value="">Ingen</option>` + visible.map(p =>
        `<option value="${p.id}" ${p.id === selectedId ? 'selected' : ''}>${escapeHtml(p.name)} (${escapeHtml(p.project_type_name)})</option>`
    ).join('');
}

export function projectSelectGroup(selectedId = null, elementId = 'trans-project') {
    if (projectCache.length === 0) return '';
    return `
        <div class="form-group">
            <label>Prosjekt (valgfritt)</label>
            <select id="${elementId}">${projectOptions(selectedId)}</select>
        </div>`;
}

export function readProjectSelect(elementId = 'trans-project') {
    const el = document.getElementById(elementId);
    if (!el) return undefined;  // no dropdown shown: leave the field out
    return el.value ? parseInt(el.value) : null;
}

/** A small dialog to set or clear the project on one transaction */
export function showProjectPicker(transaction, onSaved) {
    if (projectCache.filter(p => !p.is_closed).length === 0 && !transaction.project_id) {
        showError('Ingen åpne prosjekter. Opprett et under Rapporter → Prosjekter.');
        return;
    }
    const content = `
        <form id="project-picker-form">
            <p>${escapeHtml(transaction.description)}</p>
            ${projectSelectGroup(transaction.project_id || null, 'picker-project')}
            <div style="margin-top: 1rem;">
                <button type="submit" class="btn btn-primary">Lagre</button>
                <button type="button" class="btn btn-secondary" onclick="closeModal()">Avbryt</button>
            </div>
        </form>`;
    showModal('Velg prosjekt', content);
    document.getElementById('project-picker-form').addEventListener('submit', async (e) => {
        e.preventDefault();
        try {
            await api.setTransactionProject(transaction.id, readProjectSelect('picker-project'));
            closeModal();
            showSuccess('Prosjekt oppdatert');
            if (onSaved) await onSaved();
        } catch (error) {
            showError(error.message);
        }
    });
}

// ----------------------------------------------------------------------
// The Prosjekter tab under Rapporter: types, projects and the report
// ----------------------------------------------------------------------

class ProjectsManager {
    constructor() {
        this.types = [];
        this.projects = [];
        this._listenersAttached = false;
    }

    async init() {
        if (!this._listenersAttached) {
            document.getElementById('new-project-btn')?.addEventListener('click', () => this.showProjectModal());
            document.getElementById('new-project-type-btn')?.addEventListener('click', () => this.showTypeModal());
            document.getElementById('project-report-year')?.addEventListener('change', () => this.loadReport());
            this._listenersAttached = true;
        }
        await this.refresh();
    }

    async refresh() {
        try {
            [this.types, this.projects] = await Promise.all([api.getProjectTypes(), loadProjects()]);
        } catch (error) {
            showError('Kunne ikke laste prosjekter: ' + error.message);
            return;
        }
        this.populateYears();
        this.renderTypes();
        await this.loadReport();
    }

    populateYears() {
        const select = document.getElementById('project-report-year');
        if (!select) return;
        const current = select.value;
        const years = new Set([new Date().getFullYear()]);
        this.projects.forEach(p => {
            if (p.start_date) years.add(parseInt(p.start_date.slice(0, 4)));
            if (p.end_date) years.add(parseInt(p.end_date.slice(0, 4)));
        });
        select.innerHTML = '<option value="">Alle år</option>' +
            [...years].sort((a, b) => b - a).map(y => `<option value="${y}">${y}</option>`).join('');
        select.value = current;
    }

    renderTypes() {
        const el = document.getElementById('project-types-list');
        if (!el) return;
        if (this.types.length === 0) {
            el.innerHTML = '<p class="text-muted">Ingen prosjekttyper ennå. Lag for eksempel «Ferie» eller «Hjemreise».</p>';
            return;
        }
        el.innerHTML = `<div class="project-type-chips">${this.types.map(t => `
            <span class="project-type-chip">
                ${escapeHtml(t.name)} <small>(${t.project_count})</small>
                <button class="btn btn-sm btn-secondary" onclick="projectsManager.showTypeModal(${t.id})">Endre</button>
                ${t.project_count === 0 ? `<button class="btn btn-sm btn-danger" onclick="projectsManager.deleteType(${t.id})">Slett</button>` : ''}
            </span>`).join('')}</div>`;
    }

    async loadReport() {
        const el = document.getElementById('projects-report-content');
        if (!el) return;
        const year = document.getElementById('project-report-year')?.value;
        let report;
        try {
            report = await api.getProjectReport(year ? { year } : {});
        } catch (error) {
            el.innerHTML = `<p class="error">${escapeHtml(error.message)}</p>`;
            return;
        }
        const byId = Object.fromEntries(this.projects.map(p => [p.id, p]));
        this._reportYear = year || null;
        // A sum with lines behind it opens them, like in the budget view
        const link = (amount, args, label) => Number(amount) !== 0
            ? `<a href="#" class="drilldown-link" onclick='projectsManager.showDrilldown(${JSON.stringify(args)}, ${JSON.stringify(label).replace(/'/g, "&#39;")}); return false;'>${formatCurrency(amount)}</a>`
            : formatCurrency(amount);

        const typeRows = report.by_type_year.map(r => `
            <tr>
                <td>${r.year}</td>
                <td>${escapeHtml(r.project_type_name)}</td>
                <td style="text-align: right;">${r.project_count}</td>
                <td class="amount">${link(r.total_expense, { project_type_id: r.project_type_id, year: r.year }, `${r.project_type_name} ${r.year}`)}</td>
            </tr>`).join('');

        const projectRows = report.projects.map(p => {
            const meta = byId[p.id];
            const period = p.start_date
                ? `${formatDate(p.start_date)}${p.end_date ? ' – ' + formatDate(p.end_date) : ''}`
                : '-';
            const accounts = p.accounts.map(a => `
                <tr>
                    <td>${escapeHtml(a.account_number)}</td>
                    <td>${escapeHtml(a.account_name)}</td>
                    <td class="amount">${a.account_id ? link(a.amount, { project_id: p.id, account_id: a.account_id }, `${p.name}: ${a.account_number} ${a.account_name}`) : formatCurrency(a.amount)}</td>
                </tr>`).join('') || '<tr><td colspan="3">Ingen kostnader bokført ennå</td></tr>';
            return `
            <tr class="transaction-row">
                <td>
                    <button class="btn btn-sm" onclick="projectsManager.toggle(${p.id})" id="project-toggle-${p.id}" style="padding: 0.25rem 0.5rem;">▶</button>
                </td>
                <td>${escapeHtml(p.name)}${p.is_closed ? ' <span class="one-off-badge">Avsluttet</span>' : ''}</td>
                <td>${escapeHtml(p.project_type_name)}</td>
                <td>${period}</td>
                <td style="text-align: right;">${meta ? meta.transaction_count : ''}</td>
                <td class="amount">${link(p.total_expense, { project_id: p.id }, p.name)}</td>
                <td class="amount">${p.per_day != null ? formatCurrency(p.per_day) : '-'}</td>
                <td>
                    <button class="btn btn-sm btn-secondary" onclick="projectsManager.showProjectModal(${p.id})">Endre</button>
                    ${meta && meta.transaction_count === 0 ? `<button class="btn btn-sm btn-danger" onclick="projectsManager.deleteProject(${p.id})">Slett</button>` : ''}
                </td>
            </tr>
            <tr id="project-details-${p.id}" class="transaction-details" style="display: none;">
                <td></td>
                <td colspan="7">
                    <table class="table" style="margin-bottom: 0;">
                        <thead><tr><th>Konto</th><th>Kontonavn</th><th style="text-align: right;">Beløp</th></tr></thead>
                        <tbody>${accounts}</tbody>
                    </table>
                </td>
            </tr>`;
        }).join('');

        el.innerHTML = `
            ${report.by_type_year.length ? `
            <div class="report-section">
                <h3>Per type og år</h3>
                <table class="table">
                    <thead><tr><th>År</th><th>Type</th><th style="text-align: right;">Prosjekter</th><th style="text-align: right;">Kostnader</th></tr></thead>
                    <tbody>${typeRows}</tbody>
                </table>
            </div>` : ''}
            <div class="report-section">
                <h3>Prosjekter</h3>
                ${report.projects.length ? `
                <table class="table">
                    <thead>
                        <tr>
                            <th style="width: 30px;"></th>
                            <th>Prosjekt</th>
                            <th>Type</th>
                            <th>Periode</th>
                            <th style="text-align: right;">Bilag</th>
                            <th style="text-align: right;">Kostnader</th>
                            <th style="text-align: right;">Per dag</th>
                            <th></th>
                        </tr>
                    </thead>
                    <tbody>${projectRows}</tbody>
                </table>` : '<p class="text-muted">Ingen prosjekter ennå.</p>'}
            </div>
            <p class="text-muted">Kostnader er bokførte utgifter på bilag merket med prosjektet. Bilag i posteringskøen telles ikke før de er postert.</p>`;
    }

    async showDrilldown(args, label) {
        const params = { ...args };
        // Follow the year chosen above the report, so the lines add up to the sum clicked
        if (this._reportYear && !params.year) params.year = this._reportYear;
        let lines;
        try {
            lines = await api.getProjectDrilldown(params);
        } catch (error) {
            showError('Kunne ikke laste transaksjoner: ' + error.message);
            return;
        }
        const showProject = !args.project_id;
        const showAccount = !args.account_id;
        let total = 0;
        const rows = lines.map(l => {
            total += l.amount;
            return `<tr>
                <td style="white-space: nowrap;">${formatDate(l.date)}</td>
                <td>${escapeHtml(l.description)}</td>
                ${showProject ? `<td>${escapeHtml(l.project_name)}</td>` : ''}
                ${showAccount ? `<td>${escapeHtml(l.account_number)} ${escapeHtml(l.account_name)}</td>` : ''}
                <td style="text-align: right;">${formatCurrency(l.amount)}</td>
            </tr>`;
        }).join('');
        const cols = 3 + (showProject ? 1 : 0) + (showAccount ? 1 : 0);
        const content = `
            <div style="max-height: 70vh; overflow-y: auto;">
                <p style="color: gray; margin-bottom: 1rem;">${lines.length} posteringer</p>
                <table class="data-table" style="width: 100%; font-size: 0.85rem;">
                    <thead>
                        <tr>
                            <th>Dato</th>
                            <th>Beskrivelse</th>
                            ${showProject ? '<th>Prosjekt</th>' : ''}
                            ${showAccount ? '<th>Konto</th>' : ''}
                            <th style="text-align: right;">Beløp</th>
                        </tr>
                    </thead>
                    <tbody>
                        ${rows || `<tr><td colspan="${cols}">Ingen transaksjoner</td></tr>`}
                        <tr style="border-top: 2px solid var(--border-color, #ccc); font-weight: bold;">
                            <td colspan="${cols - 1}">Sum</td>
                            <td style="text-align: right;">${formatCurrency(total)}</td>
                        </tr>
                    </tbody>
                </table>
            </div>`;
        showModal(`${escapeHtml(label)}${params.year ? ' — ' + params.year : ''}`, content);
    }

    toggle(id) {
        const row = document.getElementById(`project-details-${id}`);
        const btn = document.getElementById(`project-toggle-${id}`);
        if (!row) return;
        const open = row.style.display === 'none';
        row.style.display = open ? 'table-row' : 'none';
        if (btn) btn.textContent = open ? '▼' : '▶';
    }

    showTypeModal(typeId = null) {
        const type = typeId ? this.types.find(t => t.id === typeId) : null;
        const content = `
            <form id="project-type-form">
                <div class="form-group">
                    <label>Navn</label>
                    <input type="text" id="project-type-name" maxlength="100" required value="${escapeHtml(type?.name || '')}" placeholder="F.eks. Ferie">
                </div>
                <button type="submit" class="btn btn-primary">Lagre</button>
                <button type="button" class="btn btn-secondary" onclick="closeModal()">Avbryt</button>
            </form>`;
        showModal(type ? 'Endre prosjekttype' : 'Ny prosjekttype', content);
        document.getElementById('project-type-form').addEventListener('submit', async (e) => {
            e.preventDefault();
            const name = document.getElementById('project-type-name').value.trim();
            try {
                if (type) await api.updateProjectType(type.id, name);
                else await api.createProjectType(name);
                closeModal();
                await this.refresh();
            } catch (error) {
                showError(error.message);
            }
        });
    }

    async deleteType(id) {
        if (!confirm('Slette prosjekttypen?')) return;
        try {
            await api.deleteProjectType(id);
            await this.refresh();
        } catch (error) {
            showError(error.message);
        }
    }

    showProjectModal(projectId = null) {
        if (this.types.length === 0) {
            showError('Lag en prosjekttype først, for eksempel «Ferie».');
            return;
        }
        const project = projectId ? this.projects.find(p => p.id === projectId) : null;
        const typeOptions = this.types.map(t =>
            `<option value="${t.id}" ${project?.project_type_id === t.id ? 'selected' : ''}>${escapeHtml(t.name)}</option>`
        ).join('');
        const content = `
            <form id="project-form">
                <div class="form-group">
                    <label>Navn</label>
                    <input type="text" id="project-name" maxlength="150" required value="${escapeHtml(project?.name || '')}" placeholder="F.eks. Gran Canaria desember 2026">
                </div>
                <div class="form-group">
                    <label>Type</label>
                    <select id="project-type">${typeOptions}</select>
                </div>
                <div class="form-group">
                    <label>Fra dato (valgfritt)</label>
                    <input type="date" id="project-start" value="${project?.start_date || ''}">
                </div>
                <div class="form-group">
                    <label>Til dato (valgfritt)</label>
                    <input type="date" id="project-end" value="${project?.end_date || ''}">
                </div>
                ${project ? `
                <div class="form-group">
                    <label><input type="checkbox" id="project-closed" ${project.is_closed ? 'checked' : ''}> Avsluttet (vises ikke lenger i valglistene)</label>
                </div>` : ''}
                <button type="submit" class="btn btn-primary">Lagre</button>
                <button type="button" class="btn btn-secondary" onclick="closeModal()">Avbryt</button>
            </form>`;
        showModal(project ? 'Endre prosjekt' : 'Nytt prosjekt', content);
        document.getElementById('project-form').addEventListener('submit', async (e) => {
            e.preventDefault();
            const data = {
                name: document.getElementById('project-name').value.trim(),
                project_type_id: parseInt(document.getElementById('project-type').value),
                start_date: document.getElementById('project-start').value || null,
                end_date: document.getElementById('project-end').value || null,
                is_closed: document.getElementById('project-closed')?.checked || false,
            };
            try {
                if (project) await api.updateProject(project.id, data);
                else await api.createProject(data);
                closeModal();
                showSuccess('Prosjekt lagret');
                await this.refresh();
            } catch (error) {
                showError(error.message);
            }
        });
    }

    async deleteProject(id) {
        if (!confirm('Slette prosjektet?')) return;
        try {
            await api.deleteProject(id);
            await this.refresh();
        } catch (error) {
            showError(error.message);
        }
    }
}

const projectsManager = new ProjectsManager();
window.projectsManager = projectsManager;
export default projectsManager;
