"""Projects: an optional tag on a transaction, grouped by a project type.

A project (a holiday, a trip home) follows costs across accounts. Most
transactions belong to none, and nothing changes for those.
"""
from collections import defaultdict
from datetime import date
from decimal import Decimal
from typing import List, Optional

from fastapi import APIRouter, Depends, HTTPException
from sqlalchemy import extract, func
from sqlalchemy.orm import Session

from backend.database import get_db
from ..models import (
    Account,
    AccountType,
    JournalEntry,
    Ledger,
    Project,
    ProjectType,
    Transaction,
    TransactionStatus,
    User,
)
from ..schemas import (
    ProjectCreate,
    ProjectOut,
    ProjectReport,
    ProjectReportAccount,
    ProjectReportLine,
    ProjectTypeCreate,
    ProjectTypeOut,
    ProjectTypeYear,
)
from ..auth import get_current_active_user, get_current_ledger, require_ledger_write

router = APIRouter(prefix="/projects", tags=["projects"])

BOOKED = (TransactionStatus.POSTED, TransactionStatus.RECONCILED)


def _expense_amount():
    return func.coalesce(func.sum(JournalEntry.debit - JournalEntry.credit), 0)


def _expense_query(db: Session, ledger_id: int):
    """Booked expense entries in the ledger, ready to group"""
    return (
        db.query(Transaction.id)
        .join(JournalEntry, JournalEntry.transaction_id == Transaction.id)
        .join(Account, Account.id == JournalEntry.account_id)
        .filter(
            Transaction.ledger_id == ledger_id,
            Transaction.project_id.isnot(None),
            Transaction.status.in_(BOOKED),
            Account.account_type == AccountType.EXPENSE,
        )
    )


def _get_type(db: Session, ledger_id: int, type_id: int) -> ProjectType:
    project_type = db.query(ProjectType).filter(
        ProjectType.id == type_id, ProjectType.ledger_id == ledger_id
    ).first()
    if not project_type:
        raise HTTPException(status_code=404, detail="Fant ikke prosjekttypen")
    return project_type


def _get_project(db: Session, ledger_id: int, project_id: int) -> Project:
    project = db.query(Project).filter(
        Project.id == project_id, Project.ledger_id == ledger_id
    ).first()
    if not project:
        raise HTTPException(status_code=404, detail="Fant ikke prosjektet")
    return project


def _check_dates(start: Optional[date], end: Optional[date]):
    if start and end and end < start:
        raise HTTPException(status_code=400, detail="Sluttdato kan ikke være før startdato")


def _project_out(db: Session, project: Project) -> ProjectOut:
    count = db.query(func.count(Transaction.id)).filter(
        Transaction.project_id == project.id
    ).scalar() or 0
    total = _expense_query(db, project.ledger_id).filter(
        Transaction.project_id == project.id
    ).with_entities(_expense_amount()).scalar() or Decimal("0")
    return ProjectOut(
        id=project.id,
        name=project.name,
        project_type_id=project.project_type_id,
        project_type_name=project.project_type.name,
        start_date=project.start_date,
        end_date=project.end_date,
        is_closed=bool(project.is_closed),
        transaction_count=count,
        total_expense=total,
    )


# ----------------------------------------------------------------------
# Project types
# ----------------------------------------------------------------------

@router.get("/types", response_model=List[ProjectTypeOut])
def list_project_types(
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_active_user),
    current_ledger: Ledger = Depends(get_current_ledger),
):
    counts = dict(
        db.query(Project.project_type_id, func.count(Project.id))
        .filter(Project.ledger_id == current_ledger.id)
        .group_by(Project.project_type_id)
        .all()
    )
    types = db.query(ProjectType).filter(
        ProjectType.ledger_id == current_ledger.id
    ).order_by(ProjectType.name).all()
    return [ProjectTypeOut(id=t.id, name=t.name, project_count=counts.get(t.id, 0)) for t in types]


def _ensure_unique_type(db: Session, ledger_id: int, name: str, exclude_id: Optional[int] = None):
    query = db.query(ProjectType).filter(
        ProjectType.ledger_id == ledger_id, ProjectType.name == name
    )
    if exclude_id:
        query = query.filter(ProjectType.id != exclude_id)
    if query.first():
        raise HTTPException(status_code=400, detail="Det finnes allerede en prosjekttype med dette navnet")


@router.post("/types", response_model=ProjectTypeOut)
def create_project_type(
    payload: ProjectTypeCreate,
    db: Session = Depends(get_db),
    current_ledger: Ledger = Depends(require_ledger_write),
):
    name = payload.name.strip()
    if not name:
        raise HTTPException(status_code=400, detail="Navn mangler")
    _ensure_unique_type(db, current_ledger.id, name)
    project_type = ProjectType(ledger_id=current_ledger.id, name=name)
    db.add(project_type)
    db.commit()
    db.refresh(project_type)
    return ProjectTypeOut(id=project_type.id, name=project_type.name, project_count=0)


@router.put("/types/{type_id}", response_model=ProjectTypeOut)
def update_project_type(
    type_id: int,
    payload: ProjectTypeCreate,
    db: Session = Depends(get_db),
    current_ledger: Ledger = Depends(require_ledger_write),
):
    project_type = _get_type(db, current_ledger.id, type_id)
    name = payload.name.strip()
    if not name:
        raise HTTPException(status_code=400, detail="Navn mangler")
    _ensure_unique_type(db, current_ledger.id, name, exclude_id=type_id)
    project_type.name = name
    db.commit()
    count = db.query(func.count(Project.id)).filter(Project.project_type_id == type_id).scalar() or 0
    return ProjectTypeOut(id=project_type.id, name=project_type.name, project_count=count)


@router.delete("/types/{type_id}")
def delete_project_type(
    type_id: int,
    db: Session = Depends(get_db),
    current_ledger: Ledger = Depends(require_ledger_write),
):
    project_type = _get_type(db, current_ledger.id, type_id)
    in_use = db.query(Project.id).filter(Project.project_type_id == type_id).first()
    if in_use:
        raise HTTPException(status_code=400, detail="Typen er i bruk på prosjekter og kan ikke slettes")
    db.delete(project_type)
    db.commit()
    return {"message": "Prosjekttypen er slettet"}


# ----------------------------------------------------------------------
# Report: what each project cost, and each type per year
# ----------------------------------------------------------------------

@router.get("/report", response_model=ProjectReport)
def project_report(
    year: Optional[int] = None,
    project_type_id: Optional[int] = None,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_active_user),
    current_ledger: Ledger = Depends(get_current_ledger),
):
    projects_q = db.query(Project).filter(Project.ledger_id == current_ledger.id)
    if project_type_id:
        projects_q = projects_q.filter(Project.project_type_id == project_type_id)
    projects = {p.id: p for p in projects_q.all()}

    base = _expense_query(db, current_ledger.id)
    if project_type_id:
        base = base.filter(Transaction.project_id.in_(list(projects) or [0]))
    if year:
        base = base.filter(extract("year", Transaction.transaction_date) == year)

    by_account = base.with_entities(
        Transaction.project_id,
        Account.id,
        Account.account_number,
        Account.account_name,
        _expense_amount(),
    ).group_by(Transaction.project_id, Account.id, Account.account_number, Account.account_name).all()

    accounts = defaultdict(list)
    totals = defaultdict(lambda: Decimal("0"))
    for project_id, acc_id, number, name, amount in by_account:
        amount = Decimal(amount or 0)
        if amount == 0:
            continue
        accounts[project_id].append(ProjectReportAccount(
            account_id=acc_id, account_number=number, account_name=name, amount=amount
        ))
        totals[project_id] += amount

    lines = []
    for project in projects.values():
        if year and project.id not in totals:
            # A project with nothing booked that year is noise in a year view,
            # unless it runs in that year
            runs_in_year = (
                (project.start_date and project.start_date.year == year)
                or (project.end_date and project.end_date.year == year)
            )
            if not runs_in_year:
                continue
        total = totals.get(project.id, Decimal("0"))
        days = None
        per_day = None
        if project.start_date and project.end_date:
            days = (project.end_date - project.start_date).days + 1
            per_day = (total / days).quantize(Decimal("0.01")) if days else None
        lines.append(ProjectReportLine(
            id=project.id,
            name=project.name,
            project_type_id=project.project_type_id,
            project_type_name=project.project_type.name,
            start_date=project.start_date,
            end_date=project.end_date,
            is_closed=bool(project.is_closed),
            total_expense=total,
            days=days,
            per_day=per_day,
            accounts=sorted(accounts.get(project.id, []), key=lambda a: a.account_number),
        ))
    lines.sort(key=lambda l: (l.start_date or date.max, l.name), reverse=True)

    year_col = extract("year", Transaction.transaction_date)
    by_type_rows = base.join(Project, Project.id == Transaction.project_id).join(
        ProjectType, ProjectType.id == Project.project_type_id
    ).with_entities(
        ProjectType.id,
        ProjectType.name,
        year_col,
        _expense_amount(),
        func.count(func.distinct(Project.id)),
    ).group_by(ProjectType.id, ProjectType.name, year_col).all()

    by_type_year = [
        ProjectTypeYear(
            project_type_id=type_id,
            project_type_name=type_name,
            year=int(yr),
            total_expense=Decimal(amount or 0),
            project_count=count,
        )
        for type_id, type_name, yr, amount, count in by_type_rows
    ]
    by_type_year.sort(key=lambda r: (-r.year, r.project_type_name))

    return ProjectReport(projects=lines, by_type_year=by_type_year)


@router.get("/drilldown")
def project_drilldown(
    project_id: Optional[int] = None,
    account_id: Optional[int] = None,
    project_type_id: Optional[int] = None,
    year: Optional[int] = None,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_active_user),
    current_ledger: Ledger = Depends(get_current_ledger),
):
    """The expense lines behind a sum in the project report"""
    if not project_id and not project_type_id:
        raise HTTPException(status_code=400, detail="project_id eller project_type_id mangler")

    query = _expense_query(db, current_ledger.id).join(
        Project, Project.id == Transaction.project_id
    )
    if project_id:
        query = query.filter(Transaction.project_id == project_id)
    if project_type_id:
        query = query.filter(Project.project_type_id == project_type_id)
    if account_id:
        query = query.filter(JournalEntry.account_id == account_id)
    if year:
        query = query.filter(extract("year", Transaction.transaction_date) == year)

    rows = query.with_entities(
        Transaction.id,
        Transaction.transaction_date,
        Transaction.description,
        Project.name,
        Account.account_number,
        Account.account_name,
        JournalEntry.debit,
        JournalEntry.credit,
    ).order_by(Transaction.transaction_date, Transaction.id).all()

    return [{
        "id": r.id,
        "date": r.transaction_date.isoformat(),
        "description": r.description,
        "project_name": r.name,
        "account_number": r.account_number,
        "account_name": r.account_name,
        "debit": float(r.debit or 0),
        "credit": float(r.credit or 0),
        "amount": float((r.debit or 0) - (r.credit or 0)),
    } for r in rows]


# ----------------------------------------------------------------------
# Projects
# ----------------------------------------------------------------------

@router.get("/", response_model=List[ProjectOut])
def list_projects(
    include_closed: bool = True,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_active_user),
    current_ledger: Ledger = Depends(get_current_ledger),
):
    query = db.query(Project).filter(Project.ledger_id == current_ledger.id)
    if not include_closed:
        query = query.filter(Project.is_closed == False)  # noqa: E712
    projects = query.all()

    counts = dict(
        db.query(Transaction.project_id, func.count(Transaction.id))
        .filter(Transaction.ledger_id == current_ledger.id, Transaction.project_id.isnot(None))
        .group_by(Transaction.project_id)
        .all()
    )
    totals = dict(
        _expense_query(db, current_ledger.id)
        .with_entities(Transaction.project_id, _expense_amount())
        .group_by(Transaction.project_id)
        .all()
    )
    result = [
        ProjectOut(
            id=p.id,
            name=p.name,
            project_type_id=p.project_type_id,
            project_type_name=p.project_type.name,
            start_date=p.start_date,
            end_date=p.end_date,
            is_closed=bool(p.is_closed),
            transaction_count=counts.get(p.id, 0),
            total_expense=Decimal(totals.get(p.id, 0) or 0),
        )
        for p in projects
    ]
    # Open first, newest first within each group
    result.sort(key=lambda p: (p.start_date or date.max, p.id), reverse=True)
    result.sort(key=lambda p: p.is_closed)
    return result


@router.post("/", response_model=ProjectOut)
def create_project(
    payload: ProjectCreate,
    db: Session = Depends(get_db),
    current_ledger: Ledger = Depends(require_ledger_write),
):
    _get_type(db, current_ledger.id, payload.project_type_id)
    _check_dates(payload.start_date, payload.end_date)
    name = payload.name.strip()
    if not name:
        raise HTTPException(status_code=400, detail="Navn mangler")
    project = Project(
        ledger_id=current_ledger.id,
        project_type_id=payload.project_type_id,
        name=name,
        start_date=payload.start_date,
        end_date=payload.end_date,
        is_closed=payload.is_closed,
    )
    db.add(project)
    db.commit()
    db.refresh(project)
    return _project_out(db, project)


@router.get("/{project_id}", response_model=ProjectOut)
def get_project(
    project_id: int,
    db: Session = Depends(get_db),
    current_user: User = Depends(get_current_active_user),
    current_ledger: Ledger = Depends(get_current_ledger),
):
    return _project_out(db, _get_project(db, current_ledger.id, project_id))


@router.put("/{project_id}", response_model=ProjectOut)
def update_project(
    project_id: int,
    payload: ProjectCreate,
    db: Session = Depends(get_db),
    current_ledger: Ledger = Depends(require_ledger_write),
):
    project = _get_project(db, current_ledger.id, project_id)
    _get_type(db, current_ledger.id, payload.project_type_id)
    _check_dates(payload.start_date, payload.end_date)
    name = payload.name.strip()
    if not name:
        raise HTTPException(status_code=400, detail="Navn mangler")
    project.name = name
    project.project_type_id = payload.project_type_id
    project.start_date = payload.start_date
    project.end_date = payload.end_date
    project.is_closed = payload.is_closed
    db.commit()
    db.refresh(project)
    return _project_out(db, project)


@router.delete("/{project_id}")
def delete_project(
    project_id: int,
    db: Session = Depends(get_db),
    current_ledger: Ledger = Depends(require_ledger_write),
):
    project = _get_project(db, current_ledger.id, project_id)
    in_use = db.query(Transaction.id).filter(Transaction.project_id == project_id).first()
    if in_use:
        raise HTTPException(
            status_code=400,
            detail="Prosjektet har bilag og kan ikke slettes. Avslutt det i stedet.",
        )
    db.delete(project)
    db.commit()
    return {"message": "Prosjektet er slettet"}
