from datetime import datetime, timezone
from fastapi import FastAPI, Query
from dotenv import load_dotenv
from .schemas import Event, ScanResponse
from .providers import get_events, SPORTS
from .filters import is_eligible_event, sort_events
from .accuracy import router as accuracy_router

load_dotenv()
app = FastAPI(title="GOAL SCANNER API", version="1.1.0", description="Sports fixtures scanner with prediction accuracy ledger")
app.include_router(accuracy_router)

@app.get("/health")
async def health():
    return {"status": "ok", "service": "goal-scanner-backend", "time": datetime.now(timezone.utc)}

@app.get("/api/v1/sports")
async def sports():
    return {"sports": list(SPORTS)}

@app.get("/api/v1/scan", response_model=ScanResponse)
async def scan(sport: str = Query("football", pattern="^(football|hockey|basketball|handball)$"),
               only_verified: bool = Query(False)):
    rows, providers = await get_events(sport)
    eligible = [r for r in rows if is_eligible_event(r)]
    countries = sorted({str(r.get("country") or "").strip() for r in rows if str(r.get("country") or "").strip()}, key=str.casefold)
    if only_verified:
        eligible = [r for r in eligible if r.get("data_verified")]
    events = []
    for row in sort_events(eligible):
        try:
            events.append(Event(**row))
        except Exception:
            continue
    note = ("Подтверждённые матчи по строгим правилам." if events else
            "Нет матчей, прошедших строгую проверку. Доступные источники не подтверждают одновременно AiScore, Flashscore, российскую БК и уровень лиги 1–3. Список не заполняется вымышленными событиями.")
    return ScanResponse(sport=sport, countries=countries, events=events, providers=providers, note=note)
