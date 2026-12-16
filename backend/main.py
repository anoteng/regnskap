from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware
from fastapi.staticfiles import StaticFiles
from fastapi.responses import FileResponse, Response
from backend.app.routes import auth, accounts, bank_accounts, transactions, categories, budgets, reports, csv_mappings, ledgers, receipts, passkey, admin, bank_admin, bank_connections, chart_templates, exports, internal, planned_transactions, settlement, fire, api_tokens, v1, ai_import, market_values, projects

app = FastAPI(
    title="Privatregnskap.eu API",
    description="Personal accounting application with double-entry bookkeeping",
    version="1.0.0"
)

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)


@app.middleware("http")
async def revalidate_static_assets(request, call_next):
    # ES-module imports (./api.js) carry no cache-busting query, so browsers
    # and Cloudflare must revalidate them (ETag -> 304) instead of reusing a
    # stale copy for hours after a deploy
    response = await call_next(request)
    if request.url.path.startswith("/static/") or request.url.path in ("/", "/index.html"):
        response.headers["Cache-Control"] = "no-cache"
    return response

app.include_router(auth.router, prefix="/api")
app.include_router(passkey.router, prefix="/api")
app.include_router(ledgers.router, prefix="/api")
app.include_router(chart_templates.router, prefix="/api")
app.include_router(accounts.router, prefix="/api")
app.include_router(bank_accounts.router, prefix="/api")
app.include_router(transactions.router, prefix="/api")
app.include_router(categories.router, prefix="/api")
app.include_router(budgets.router, prefix="/api")
app.include_router(reports.router, prefix="/api")
app.include_router(csv_mappings.router, prefix="/api")
app.include_router(receipts.router, prefix="/api")
app.include_router(planned_transactions.router, prefix="/api")
app.include_router(settlement.router, prefix="/api")
app.include_router(fire.router, prefix="/api")
app.include_router(admin.router, prefix="/api")
app.include_router(bank_admin.router, prefix="/api")
app.include_router(bank_connections.router, prefix="/api")
app.include_router(exports.router, prefix="/api")
app.include_router(internal.router, prefix="/api")
app.include_router(api_tokens.router, prefix="/api")
app.include_router(v1.router, prefix="/api")
app.include_router(ai_import.router, prefix="/api")
app.include_router(market_values.router, prefix="/api")
app.include_router(projects.router, prefix="/api")


@app.get("/api/health")
def health_check():
    return {"status": "healthy"}


# PWA routes (must be before mount)
@app.get("/kvittering")
def mobile_app():
    return FileResponse("frontend/kvittering.html")


@app.get("/manifest.json")
def manifest():
    return FileResponse("frontend/manifest.json")


@app.get("/sw.js")
def service_worker():
    return FileResponse("frontend/sw.js")


@app.get("/app-download")
def download_app():
    response = FileResponse(
        "android/dist/privatregnskap-0.2.0-debug.apk",
        media_type="application/vnd.android.package-archive",
        filename="privatregnskap-0.2.0-debug.apk"
    )
    response.headers["Cache-Control"] = "no-store"
    return response


app.mount("/", StaticFiles(directory="frontend", html=True), name="frontend")
