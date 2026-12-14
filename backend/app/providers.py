"""Explicit provider adapters. No adapter claims bookmaker/cross-source verification."""
from datetime import datetime, timezone
from typing import Any
import os
import httpx

SPORTS = ("football", "hockey", "basketball", "handball")
SPORT_MAP = {"football": "soccer", "hockey": "hockey", "basketball": "basketball", "handball": "handball"}

def _status(name: str, status: str, **extra):
    return {"name": name, "status": status, **extra}

async def football_data_events() -> tuple[list[dict[str, Any]], dict[str, Any]]:
    token = os.getenv("FOOTBALL_DATA_TOKEN", "").strip()
    if os.getenv("FOOTBALL_DATA_ENABLED", "false").lower() != "true" or not token:
        return [], _status("football-data.org", "disabled", reason="Нужны FOOTBALL_DATA_ENABLED=true и личный токен.")
    # Competition codes supported by football-data.org free plan may change; request a broad match list.
    headers = {"X-Auth-Token": token, "User-Agent": "GoalScanner/1.0"}
    try:
        async with httpx.AsyncClient(timeout=15.0, headers=headers) as client:
            response = await client.get("https://api.football-data.org/v4/matches")
            response.raise_for_status()
            payload = response.json()
        normalized = []
        for row in payload.get("matches", []):
            home = (row.get("homeTeam") or {}).get("name")
            away = (row.get("awayTeam") or {}).get("name")
            if not home or not away:
                continue
            comp = row.get("competition") or {}
            area = row.get("area") or {}
            normalized.append({
                "id": str(row.get("id")),
                "sport": "football",
                "league": str(comp.get("name") or ""),
                "country": str(area.get("name") or ""),
                "league_tier": None,  # Never infer tier from competition name.
                "home_name": str(home), "away_name": str(away),
                "start_time": row.get("utcDate"),
                "status": str(row.get("status") or "scheduled").lower(),
                "home_score": ((row.get("score") or {}).get("fullTime") or {}).get("home"),
                "away_score": ((row.get("score") or {}).get("fullTime") or {}).get("away"),
                "source": "football-data.org",
                "sources_found": ["football-data.org"],
                "bookmakers_found": [],
                "fetched_at": datetime.now(timezone.utc),
                "data_verified": False,
                "verification_note": "Один источник; уровень лиги и букмекерское подтверждение отсутствуют.",
            })
        return normalized, _status("football-data.org", "ok", count=len(normalized))
    except Exception as exc:
        return [], _status("football-data.org", "error", reason=str(exc)[:240])

async def live2sport_events(sport: str) -> tuple[list[dict[str, Any]], dict[str, Any]]:
    if os.getenv("LIVE2SPORT_ENABLED", "false").lower() != "true":
        return [], _status("Live2Sport", "disabled", reason="Включайте только после проверки актуальных условий API.")
    url = os.getenv("LIVE2SPORT_URL", "https://live2sport.com/api/v1/matches")
    params = {"sport": SPORT_MAP[sport], "limit": 100}
    try:
        async with httpx.AsyncClient(timeout=12.0, headers={"User-Agent": "GoalScanner/1.0"}) as client:
            response = await client.get(url, params=params)
            response.raise_for_status()
            payload = response.json()
        rows = payload if isinstance(payload, list) else payload.get("matches", payload.get("data", []))
        normalized = []
        for row in rows if isinstance(rows, list) else []:
            home = row.get("home_name") or row.get("home") or row.get("home_team")
            away = row.get("away_name") or row.get("away") or row.get("away_team")
            if isinstance(home, dict): home = home.get("name")
            if isinstance(away, dict): away = away.get("name")
            if not home or not away: continue
            normalized.append({
                "id": str(row.get("id") or row.get("match_id") or f"{home}-{away}"),
                "sport": sport, "league": str(row.get("league") or row.get("competition") or ""),
                "country": str(row.get("country") or ""), "league_tier": None,
                "home_name": str(home), "away_name": str(away),
                "start_time": row.get("kickoff_utc") or row.get("start_time") or row.get("date"),
                "status": str(row.get("status") or "scheduled"),
                "home_score": row.get("home_score"), "away_score": row.get("away_score"),
                "source": "Live2Sport", "sources_found": ["live2sport"], "bookmakers_found": [],
                "fetched_at": datetime.now(timezone.utc), "data_verified": False,
                "verification_note": "Один источник; уровень лиги и букмекерское подтверждение отсутствуют.",
            })
        return normalized, _status("Live2Sport", "ok", count=len(normalized))
    except Exception as exc:
        return [], _status("Live2Sport", "error", reason=str(exc)[:240])

async def get_events(sport: str):
    providers = []
    rows = []
    if sport == "football":
        found, status = await football_data_events()
        rows.extend(found); providers.append(status)
    found, status = await live2sport_events(sport)
    rows.extend(found); providers.append(status)
    # De-duplicate conservatively by normalized teams + kickoff.
    seen, unique = set(), []
    for row in rows:
        key = (row["sport"], row["home_name"].casefold(), row["away_name"].casefold(), str(row.get("start_time")))
        if key not in seen:
            seen.add(key); unique.append(row)
    return unique, providers
