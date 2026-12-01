import api from './api.js?v=37';

// Until Vipps is in place, upgrades and trial months are handled by email
export const CONTACT_EMAIL = 'privacy@privatregnskap.eu';

const GB = 1024 * 1024 * 1024;

function escapeHtml(text) {
    const div = document.createElement('div');
    div.textContent = text ?? '';
    return div.innerHTML;
}

function formatBytes(bytes) {
    if (bytes >= GB) return `${(bytes / GB).toLocaleString('nb-NO', { maximumFractionDigits: 1 })} GB`;
    const mb = bytes / (1024 * 1024);
    return `${mb.toLocaleString('nb-NO', { maximumFractionDigits: mb < 10 ? 1 : 0 })} MB`;
}

function formatPrice(plan) {
    if (!plan.price_monthly) return '0 kr';
    const yearly = plan.price_yearly ? ` eller ${plan.price_yearly} kr/år` : '';
    return `${plan.price_monthly} kr/mnd${yearly}`;
}

class SubscriptionManager {
    async load() {
        const container = document.getElementById('subscription-card');
        if (!container) return;
        try {
            this.render(container, await api.request('/auth/me/subscription'));
        } catch (error) {
            container.innerHTML = `<h2>Abonnement</h2><p class="subtitle">Kunne ikke hente abonnement: ${escapeHtml(error.message)}</p>`;
        }
    }

    render(container, sub) {
        let status = `Du har <strong>${escapeHtml(sub.plan_name)}</strong>.`;
        if (sub.is_free_forever) {
            status += ' Gratis for alltid.';
        } else if (sub.expires_at) {
            const until = new Date(sub.expires_at).toLocaleDateString('nb-NO');
            status += ` Gjelder til ${until}, deretter Gratis om det ikke fornyes.`;
        }

        const storage = sub.storage || {};
        let storageHtml = '';
        if (storage.limit_bytes) {
            const share = Math.min(100, Math.round(storage.used_bytes / storage.limit_bytes * 100));
            const state = storage.full ? 'full' : (storage.warning ? 'warning' : '');
            storageHtml = `
                <div class="storage-meter ${state}">
                    <div class="storage-meter-label">
                        <span>Lagring for vedlegg</span>
                        <span>${formatBytes(storage.used_bytes)} av ${formatBytes(storage.limit_bytes)}</span>
                    </div>
                    <div class="storage-meter-bar"><div style="width: ${share}%"></div></div>
                    ${storage.full
                        ? '<p class="storage-meter-note">Lagringsplassen er full. Vedleggene dine er fortsatt tilgjengelige, men nye kan ikke lastes opp før du har kjøpt mer plass.</p>'
                        : storage.warning
                            ? '<p class="storage-meter-note">Du har brukt over 80 % av lagringsplassen.</p>'
                            : ''}
                </div>`;
        } else if (storage.used_bytes) {
            storageHtml = `<p class="subtitle">Vedleggene dine bruker ${formatBytes(storage.used_bytes)}.</p>`;
        }

        const rows = (sub.plans || []).map(plan => `
            <tr class="${plan.tier === sub.tier ? 'current' : ''}">
                <td>${escapeHtml(plan.name)}${plan.tier === sub.tier ? ' <small>(ditt nivå)</small>' : ''}</td>
                <td>${formatPrice(plan)}</td>
                <td>${plan.max_storage_mb ? `${plan.max_storage_mb / 1024} GB` : ''}</td>
            </tr>`).join('');

        const subject = encodeURIComponent('Abonnement på Privatregnskap.eu');
        container.innerHTML = `
            <h2>Abonnement</h2>
            <p>${status}</p>
            ${storageHtml}
            <table class="subscription-plans">
                <thead><tr><th>Nivå</th><th>Pris</th><th>Lagring</th></tr></thead>
                <tbody>${rows}</tbody>
            </table>
            <p class="subtitle">Mer lagring: 10 GB for 20 kr/år, i tillegg til det som følger med nivået.</p>
            <p>
                Betaling med Vipps kommer. Inntil da ordner vi oppgradering manuelt: send en e-post til
                <a href="mailto:${CONTACT_EMAIL}?subject=${subject}">${CONTACT_EMAIL}</a>.
                Vil du prøve Basic eller Premium gratis i en måned først, skriv det i e-posten.
            </p>`;
    }
}

export default new SubscriptionManager();
