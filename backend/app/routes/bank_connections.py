"""
Bank Connection Routes

User-facing endpoints for:
- Connecting bank accounts
- OAuth callback handling
- Syncing transactions
- Receiving transactions the user's own device has fetched
- Disconnecting banks
"""

import json

from fastapi import APIRouter, Depends, HTTPException, status, Query, Request
from fastapi.responses import RedirectResponse
from sqlalchemy.orm import Session
from typing import List, Optional, Dict
from datetime import date, datetime

from backend.database import get_db
from backend.app import models, schemas
from backend.app.auth import get_current_active_user, get_current_ledger
from backend.app.bank_integration.service import BankIntegrationService, DEVICE_ERROR_PREFIX
from backend.app.subscriptions import require_bank_integration


router = APIRouter(prefix="/bank-connections", tags=["bank-connections"])

# bank_transactions.raw_data is TEXT. What does not fit is dropped rather than
# cut, since half a JSON document is worth less than none.
MAX_RAW_DATA_CHARS = 60000


def _sync_response(result: Dict) -> schemas.SyncResponse:
    """Turn the service's result into the response a sync or an upload gives."""
    message = result.get('message')
    if not message and result['errors']:
        if isinstance(result['errors'], list):
            # Include the first error message for context
            message = result['errors'][0] if len(result['errors']) == 1 else f"{len(result['errors'])} errors occurred: {result['errors'][0]}"
        else:
            message = str(result['errors'])

    return schemas.SyncResponse(
        status=result['status'],
        transactions_fetched=result.get('transactions_fetched', 0),
        imported=result['imported'],
        duplicates=result['duplicates'],
        message=message
    )


def _push_connection_out(connection: models.BankConnection) -> schemas.PushConnection:
    return schemas.PushConnection(
        id=connection.id,
        bank_account_id=connection.bank_account_id,
        bank_account_name=connection.bank_account.name if connection.bank_account else None,
        external_bank_id=connection.external_bank_id,
        external_account_id=connection.external_account_id,
        external_account_name=connection.external_account_name,
        status=connection.status.value,
        connection_error=connection.connection_error,
        initial_sync_from_date=connection.initial_sync_from_date,
        last_successful_sync_at=connection.last_successful_sync_at
    )


@router.get("/providers")
def list_available_providers(
    db: Session = Depends(get_db),
    current_user: models.User = Depends(get_current_active_user)
) -> List[Dict]:
    """
    List available bank providers for connection.

    Returns only active providers.
    """
    providers = db.query(models.BankProvider).filter(
        models.BankProvider.is_active == True
    ).all()

    return [
        {
            'id': p.id,
            'name': p.name,
            'display_name': p.display_name,
            'environment': p.environment
        }
        for p in providers
    ]


@router.get("/aspsps")
async def list_aspsps(
    country: Optional[str] = Query(None, description="Country code filter (e.g., 'NO', 'SE')"),
    provider_id: Optional[int] = Query(None, description="Provider ID"),
    db: Session = Depends(get_db),
    current_user: models.User = Depends(get_current_active_user)
) -> Dict:
    """
    List available banks (ASPSPs) from the banking provider.

    Fetches the list directly from Enable Banking API to ensure it's always up to date.
    """
    # Find the provider to use
    if provider_id:
        provider_model = db.query(models.BankProvider).get(provider_id)
    else:
        # Use first active provider
        provider_model = db.query(models.BankProvider).filter(
            models.BankProvider.is_active == True
        ).first()

    if not provider_model:
        raise HTTPException(status_code=404, detail="No active provider found")

    service = BankIntegrationService(db)
    provider = service._get_provider(provider_model.id)

    # Check if provider supports listing ASPSPs
    if not hasattr(provider, 'list_aspsps'):
        raise HTTPException(status_code=400, detail="Provider does not support ASPSP listing")

    try:
        aspsps = await provider.list_aspsps(country=country)

        # Return simplified list for frontend
        result = []
        for aspsp in aspsps:
            result.append({
                'name': aspsp.get('name', ''),
                'country': aspsp.get('country', ''),
                'logo': aspsp.get('logo', ''),
                'bic': aspsp.get('bic', ''),
                'beta': aspsp.get('beta', False),
                'psu_types': aspsp.get('psu_types', []),
            })

        # Sort by name within each country
        result.sort(key=lambda x: (x['country'], x['name']))

        # Extract unique countries
        countries = sorted(set(a['country'] for a in result))

        return {
            'aspsps': result,
            'countries': countries
        }
    except Exception as e:
        raise HTTPException(status_code=500, detail=f"Could not fetch banks: {str(e)}")


@router.post("/connect", response_model=schemas.OAuthInitiateResponse)
async def initiate_bank_connection(
    connection_request: schemas.BankConnectionCreate,
    db: Session = Depends(get_db),
    current_user: models.User = Depends(get_current_active_user),
    current_ledger: models.Ledger = Depends(get_current_ledger)
):
    """
    Initiate OAuth flow for connecting a bank account.

    Returns authorization URL that user should be redirected to.

    Example:
        POST /bank-connections/connect
        {
            "bank_account_id": 1,
            "provider_id": 1,
            "external_bank_id": "NO_DNB"  // Optional
        }

        Response:
        {
            "authorization_url": "https://api.enablebanking.com/auth?...",
            "state_token": "abc123..."
        }
    """
    require_bank_integration(current_user, db)

    # Verify bank account exists and belongs to current ledger
    bank_account = db.query(models.BankAccount).get(connection_request.bank_account_id)
    if not bank_account:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Bank account not found"
        )

    if bank_account.ledger_id != current_ledger.id:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Bank account does not belong to current ledger"
        )

    # Check if already connected
    existing = db.query(models.BankConnection).filter(
        models.BankConnection.bank_account_id == connection_request.bank_account_id,
        models.BankConnection.status == models.BankConnectionStatus.ACTIVE
    ).first()

    if existing:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Bank account already connected. Disconnect first to reconnect."
        )

    # Verify provider exists and is active
    provider = db.query(models.BankProvider).get(connection_request.provider_id)
    if not provider or not provider.is_active:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Provider not found or not active"
        )

    # Build redirect URI (should be configured based on environment)
    # For now, assume it's the current domain + /bank-connections/oauth/callback
    import os
    base_url = os.getenv('FRONTEND_URL', 'http://localhost:8002')
    redirect_uri = f"{base_url}/api/bank-connections/oauth/callback"

    # Start OAuth flow
    service = BankIntegrationService(db)
    result = await service.start_oauth_flow(
        user=current_user,
        ledger=current_ledger,
        bank_account=bank_account,
        provider_id=connection_request.provider_id,
        redirect_uri=redirect_uri,
        external_bank_id=connection_request.external_bank_id,
        initial_sync_from_date=connection_request.initial_sync_from_date
    )

    return result


@router.get("/oauth/callback")
async def oauth_callback(
    state: str = Query(..., description="CSRF state token"),
    code: str = Query(..., description="Authorization code"),
    db: Session = Depends(get_db)
):
    """
    OAuth callback endpoint.

    Bank redirects user here after authorization.
    Exchanges code for tokens and redirects to account selection page.
    """
    import os
    from urllib.parse import urlencode
    frontend_url = os.getenv('FRONTEND_URL', 'http://localhost:8002')
    redirect_uri = f"{frontend_url}/api/bank-connections/oauth/callback"

    try:
        service = BankIntegrationService(db)
        result = await service.handle_oauth_callback(
            state_token=state,
            authorization_code=code,
            redirect_uri=redirect_uri
        )

        # Redirect to account selection page with state token
        query_params = urlencode({'state': result['state_token']})
        return RedirectResponse(
            url=f"{frontend_url}/bank-connection-select.html?{query_params}"
        )

    except ValueError as e:
        # Invalid state, expired, or already used
        return RedirectResponse(
            url=f"{frontend_url}/?view=bank-connections&error=invalid_state&message={str(e)}"
        )
    except Exception as e:
        # Other errors (token exchange failed, etc.)
        return RedirectResponse(
            url=f"{frontend_url}/?view=bank-connections&error=connection_failed&message={str(e)}"
        )


@router.post("/select-account")
async def select_account(
    request: schemas.AccountSelectionRequest,
    db: Session = Depends(get_db)
):
    """
    Create bank connection after user selects account.

    Called from account selection page after OAuth callback.

    Example:
        POST /bank-connections/select-account
        {
            "state_token": "abc123",
            "selected_account_id": "account-uuid-456"
        }

        Response:
        {
            "success": true,
            "connection_id": 1,
            "message": "Bank connected successfully"
        }
    """
    try:
        service = BankIntegrationService(db)
        bank_connection = await service.create_connection_from_selection(
            state_token=request.state_token,
            selected_account_id=request.selected_account_id,
            bank_account_id=request.bank_account_id
        )

        return {
            "success": True,
            "connection_id": bank_connection.id,
            "message": "Bank connected successfully"
        }

    except ValueError as e:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail=str(e)
        )
    except Exception as e:
        raise HTTPException(
            status_code=status.HTTP_500_INTERNAL_SERVER_ERROR,
            detail=f"Failed to create connection: {str(e)}"
        )


@router.get("/accounts-for-selection")
async def get_accounts_for_selection(
    state_token: str = Query(..., description="OAuth state token"),
    db: Session = Depends(get_db)
):
    """
    Get available accounts for selection.

    Called by account selection page to show user which accounts they can connect.

    Example:
        GET /bank-connections/accounts-for-selection?state_token=abc123

        Response:
        {
            "accounts": [
                {
                    "account_id": "uuid-123",
                    "account_name": "Felleskonto (SavingsAccount)",
                    "iban": "93551582505",
                    "currency": "NOK"
                },
                {
                    "account_id": "uuid-456",
                    "account_name": "Kredittkort (CreditCard)",
                    "iban": null,
                    "currency": "NOK"
                }
            ],
            "bank_account_id": 1
        }
    """
    # Validate state token and get stored accounts
    oauth_state = db.query(models.OAuthState).filter(
        models.OAuthState.state_token == state_token
    ).first()

    if not oauth_state:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Invalid state token"
        )

    # Allow reusing state for multiple accounts
    # if oauth_state.used_at:
    #     raise HTTPException(
    #         status_code=status.HTTP_400_BAD_REQUEST,
    #         detail="State token already used"
    #     )

    # Use UTC for consistency with service.py
    if oauth_state.expires_at < datetime.utcnow():
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="State token expired"
        )

    if not oauth_state.accounts_data:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="No account data available"
        )

    # Parse accounts data
    import json
    stored_data = json.loads(oauth_state.accounts_data)
    accounts = stored_data['accounts']

    # Fetch available bank accounts from the ledger
    bank_accounts = db.query(models.BankAccount).filter(
        models.BankAccount.ledger_id == oauth_state.ledger_id,
        models.BankAccount.is_active == True
    ).all()

    # Convert to dict format
    bank_accounts_list = [
        {
            "id": ba.id,
            "name": ba.name,
            "account_number": ba.account_number,
            "account_type": ba.account_type
        }
        for ba in bank_accounts
    ]

    return {
        "accounts": accounts,
        "bank_accounts": bank_accounts_list,
        "bank_account_id": oauth_state.bank_account_id
    }


@router.get("/", response_model=List[schemas.BankConnection])
def list_connections(
    db: Session = Depends(get_db),
    current_user: models.User = Depends(get_current_active_user),
    current_ledger: models.Ledger = Depends(get_current_ledger)
):
    """
    List user's bank connections for current ledger.

    Returns all connections (active and disconnected).
    """
    connections = db.query(models.BankConnection).filter(
        models.BankConnection.ledger_id == current_ledger.id
    ).all()

    return connections


@router.get("/push", response_model=List[schemas.PushConnection])
def list_push_connections(
    db: Session = Depends(get_db),
    current_user: models.User = Depends(get_current_active_user),
    current_ledger: models.Ledger = Depends(get_current_ledger)
):
    """
    List the connections in the current ledger that the user's own device fills.

    What a client asks first: which accounts it is expected to upload for, and
    how far each one has come.
    """
    connections = db.query(models.BankConnection).join(
        models.BankProvider,
        models.BankProvider.id == models.BankConnection.provider_id
    ).filter(
        models.BankConnection.ledger_id == current_ledger.id,
        models.BankProvider.name == models.PUSH_PROVIDER_NAME,
        models.BankConnection.status != models.BankConnectionStatus.DISCONNECTED
    ).order_by(models.BankConnection.id).all()

    return [_push_connection_out(c) for c in connections]


@router.post("/push", response_model=schemas.PushConnection)
def create_push_connection(
    request: schemas.PushConnectionCreate,
    db: Session = Depends(get_db),
    current_user: models.User = Depends(get_current_active_user),
    current_ledger: models.Ledger = Depends(get_current_ledger)
):
    """
    Open a bank account for uploads from the user's own device.

    No OAuth: the key to the bank stays on the device. Asking again for a bank
    account that already has such a connection returns that connection.

    Open to every plan. Premium pays for the provider that fetches on the
    user's behalf; here the user's own device does the fetching and nothing
    is bought from anyone.

    Example:
        POST /bank-connections/push
        {
            "bank_account_id": 3,
            "external_account_id": "12345678903",
            "external_account_name": "Brukskonto",
            "external_bank_id": "sparebank1"
        }
    """
    service = BankIntegrationService(db)
    try:
        connection = service.create_push_connection(
            ledger_id=current_ledger.id,
            user=current_user,
            bank_account_id=request.bank_account_id,
            external_account_id=request.external_account_id,
            external_account_name=request.external_account_name,
            external_bank_id=request.external_bank_id,
            initial_sync_from_date=request.initial_sync_from_date
        )
    except ValueError as e:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail=str(e)
        )

    return _push_connection_out(connection)


@router.post("/{connection_id}/transactions", response_model=schemas.SyncResponse)
def upload_transactions(
    connection_id: int,
    upload: schemas.PushUpload,
    db: Session = Depends(get_db),
    current_user: models.User = Depends(get_current_active_user),
    current_ledger: models.Ledger = Depends(get_current_ledger)
):
    """
    Receive transactions the user's own device has fetched from the bank.

    Send booked transactions only, with the bank's own id where it is stable.
    Sending the same transaction again is harmless; it is counted as a
    duplicate. An empty list is a valid upload and says the device has looked.

    Example:
        POST /bank-connections/14/transactions
        {
            "transactions": [
                {
                    "external_id": "123456789012345678",
                    "transaction_date": "2026-11-10",
                    "amount": "-249.00",
                    "description": "Dagligvarer"
                }
            ]
        }

        Response: as for a manual sync
    """
    # Verify connection exists and belongs to current ledger
    connection = db.query(models.BankConnection).get(connection_id)
    if not connection:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Connection not found"
        )

    if connection.ledger_id != current_ledger.id:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Connection does not belong to current ledger"
        )

    if not connection.is_push:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Denne bankkoblingen tar ikke imot opplastinger."
        )

    if connection.status == models.BankConnectionStatus.DISCONNECTED:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Bankkoblingen er frakoblet."
        )

    transactions = []
    for tx in upload.transactions:
        raw_data = json.dumps(tx.raw_data, ensure_ascii=False) if tx.raw_data else None
        if raw_data and len(raw_data) > MAX_RAW_DATA_CHARS:
            raw_data = None

        transactions.append({
            'external_id': tx.external_id,
            'date': tx.transaction_date,
            'booking_date': tx.booking_date,
            'value_date': tx.value_date,
            'amount': tx.amount,
            'currency': tx.currency.upper(),
            'description': tx.description,
            'reference': tx.reference,
            'merchant_name': tx.merchant_name,
            'raw_data': raw_data
        })

    service = BankIntegrationService(db)
    result = service.receive_pushed_transactions(
        bank_connection=connection,
        user=current_user,
        transactions=transactions
    )

    return _sync_response(result)


@router.post("/{connection_id}/sync", response_model=schemas.SyncResponse)
async def manual_sync(
    connection_id: int,
    request: Request,
    sync_params: Optional[schemas.SyncParams] = None,
    db: Session = Depends(get_db),
    current_user: models.User = Depends(get_current_active_user),
    current_ledger: models.Ledger = Depends(get_current_ledger)
):
    """
    Manually trigger transaction sync for a connection.

    Optional date range can be specified, otherwise syncs from last sync.

    Example:
        POST /bank-connections/1/sync
        {
            "from_date": "2024-01-01",
            "to_date": "2024-01-31"
        }

        Response:
        {
            "status": "success",
            "transactions_fetched": 15,
            "imported": 12,
            "duplicates": 3,
            "message": null
        }
    """
    # Verify connection exists and belongs to current ledger
    connection = db.query(models.BankConnection).get(connection_id)
    if not connection:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Connection not found"
        )

    if connection.ledger_id != current_ledger.id:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Connection does not belong to current ledger"
        )

    if connection.status == models.BankConnectionStatus.DISCONNECTED:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Connection is disconnected. Reconnect first."
        )

    if connection.is_push:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Denne kontoen fylles fra din egen enhet og kan ikke synkroniseres herfra."
        )

    # Sync transactions
    service = BankIntegrationService(db)

    from_date = sync_params.from_date if sync_params else None
    to_date = sync_params.to_date if sync_params else None

    # Extract PSU headers required by some ASPSPs (e.g. Bank Norwegian)
    psu_ip = request.client.host if request.client else None
    psu_ua = request.headers.get('user-agent')

    result = await service.sync_transactions(
        bank_connection=connection,
        user=current_user,
        from_date=from_date,
        to_date=to_date,
        sync_type=models.BankSyncType.MANUAL,
        psu_ip_address=psu_ip,
        psu_user_agent=psu_ua
    )

    return _sync_response(result)


@router.delete("/{connection_id}")
async def disconnect_bank(
    connection_id: int,
    db: Session = Depends(get_db),
    current_user: models.User = Depends(get_current_active_user),
    current_ledger: models.Ledger = Depends(get_current_ledger)
):
    """
    Disconnect bank account.

    Revokes OAuth tokens and marks connection as disconnected.
    """
    # Verify connection exists and belongs to current ledger
    connection = db.query(models.BankConnection).get(connection_id)
    if not connection:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Connection not found"
        )

    if connection.ledger_id != current_ledger.id:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Connection does not belong to current ledger"
        )

    # Disconnect
    service = BankIntegrationService(db)
    await service.disconnect_bank(connection, current_user)

    return {"message": "Bank disconnected successfully"}


@router.post("/{connection_id}/reauthorize", response_model=schemas.OAuthInitiateResponse)
async def reauthorize_bank_connection(
    connection_id: int,
    db: Session = Depends(get_db),
    current_user: models.User = Depends(get_current_active_user),
    current_ledger: models.Ledger = Depends(get_current_ledger)
):
    """
    Re-authorize an existing bank connection.

    This is useful when:
    - Session has expired (EXPIRED_SESSION error)
    - ASPSP_ERROR occurs due to stale session
    - Account IDs need to be refreshed

    Returns new authorization URL. After user authorizes, the existing
    connection will be updated with new tokens and account IDs.
    """
    require_bank_integration(current_user, db)

    # Verify connection exists and belongs to current ledger
    connection = db.query(models.BankConnection).get(connection_id)
    if not connection:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Connection not found"
        )

    if connection.ledger_id != current_ledger.id:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Connection does not belong to current ledger"
        )

    if connection.is_push:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Denne kontoen fylles fra din egen enhet. Innloggingen mot banken fornyes der."
        )

    # Get associated bank account
    bank_account = db.query(models.BankAccount).get(connection.bank_account_id)
    if not bank_account:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Associated bank account not found"
        )

    # Note: Connection status will be updated to ACTIVE after successful re-authorization
    # in the account selection flow

    # Build redirect URI
    import os
    base_url = os.getenv('FRONTEND_URL', 'http://localhost:8002')
    redirect_uri = f"{base_url}/api/bank-connections/oauth/callback"

    # Start OAuth flow (will update existing connection via bank_account_id)
    # Use the same ASPSP (bank) as the original connection
    service = BankIntegrationService(db)
    result = await service.start_oauth_flow(
        user=current_user,
        ledger=current_ledger,
        bank_account=bank_account,
        provider_id=connection.provider_id,
        redirect_uri=redirect_uri,
        external_bank_id=connection.external_bank_id  # Use stored bank ID
    )

    return result


@router.get("/{connection_id}/logs", response_model=List[schemas.BankSyncLog])
def get_sync_logs(
    connection_id: int,
    limit: int = Query(50, ge=1, le=100),
    db: Session = Depends(get_db),
    current_user: models.User = Depends(get_current_active_user),
    current_ledger: models.Ledger = Depends(get_current_ledger)
):
    """
    Get sync history for a connection.

    Returns recent sync logs with results and error messages.
    """
    from sqlalchemy import desc

    # Verify connection exists and belongs to current ledger
    connection = db.query(models.BankConnection).get(connection_id)
    if not connection:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Connection not found"
        )

    if connection.ledger_id != current_ledger.id:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Connection does not belong to current ledger"
        )

    # Get logs
    logs = db.query(models.BankSyncLog).filter(
        models.BankSyncLog.bank_connection_id == connection_id
    ).order_by(
        desc(models.BankSyncLog.started_at)
    ).limit(limit).all()

    return logs


@router.post("/{connection_id}/device-error", response_model=schemas.PushConnection)
def report_device_error(
    connection_id: int,
    report: schemas.PushDeviceError,
    db: Session = Depends(get_db),
    current_user: models.User = Depends(get_current_active_user),
    current_ledger: models.Ledger = Depends(get_current_ledger)
):
    """
    Record that the user's device tried to sync and failed before it could upload.

    Without this, a device that cannot reach the bank looks the same from here
    as one that has stopped trying. The message is shown on the connection and
    in the email sent when it goes quiet. The connection's status is left
    alone; the next successful upload clears the message.

    Example:
        POST /bank-connections/14/device-error
        {"message": "Innloggingen i banken er utløpt."}
    """
    connection = db.query(models.BankConnection).get(connection_id)
    if not connection:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Connection not found")
    if connection.ledger_id != current_ledger.id:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Connection does not belong to current ledger"
        )
    if not connection.is_push:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Denne bankkoblingen tar ikke imot opplastinger."
        )
    if connection.status == models.BankConnectionStatus.DISCONNECTED:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Bankkoblingen er frakoblet.")

    message = report.message.strip()
    now = datetime.utcnow()
    connection.last_sync_at = now
    connection.connection_error = f"{DEVICE_ERROR_PREFIX}{message}"[:500]
    db.add(models.BankSyncLog(
        bank_connection_id=connection.id,
        sync_type=models.BankSyncType.PUSH,
        sync_status=models.BankSyncStatus.FAILED,
        transactions_fetched=0,
        error_message=message,
        started_at=now,
        completed_at=now,
        duration_seconds=0,
        triggered_by=current_user.id
    ))
    db.commit()
    db.refresh(connection)
    return _push_connection_out(connection)


@router.get("/{connection_id}/transactions", response_model=List[schemas.BankTransaction])
def get_fetched_transactions(
    connection_id: int,
    status: Optional[str] = Query(None, description="Filter by import status"),
    limit: int = Query(100, ge=1, le=500),
    db: Session = Depends(get_db),
    current_user: models.User = Depends(get_current_active_user),
    current_ledger: models.Ledger = Depends(get_current_ledger)
):
    """
    Get fetched transactions for a connection.

    Useful for debugging and reviewing what was imported.
    """
    from sqlalchemy import desc

    # Verify connection exists and belongs to current ledger
    connection = db.query(models.BankConnection).get(connection_id)
    if not connection:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Connection not found"
        )

    if connection.ledger_id != current_ledger.id:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Connection does not belong to current ledger"
        )

    # Build query
    query = db.query(models.BankTransaction).filter(
        models.BankTransaction.bank_connection_id == connection_id
    )

    # Filter by status if specified
    if status:
        try:
            import_status = models.BankTransactionImportStatus(status)
            query = query.filter(models.BankTransaction.import_status == import_status)
        except ValueError:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail=f"Invalid import status: {status}"
            )

    # Get transactions
    transactions = query.order_by(
        desc(models.BankTransaction.transaction_date)
    ).limit(limit).all()

    return transactions
