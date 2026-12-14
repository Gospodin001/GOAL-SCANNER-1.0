"""Strict eligibility and deterministic country/time sorting."""
import re
from datetime import datetime, timezone
from functools import cmp_to_key
import locale

REQUIRED_SOURCES = {"aiscore", "flashscore"}
ALLOWED_BOOKMAKERS = {"fonbet", "winline", "betcity"}
EXCLUDED_PATTERNS = re.compile(
    r"\b(women|woman|female|ladies|girls|wfc|u\s?\d{1,2}|under\s?\d{1,2}|"
    r"youth|junior|juvenil|academy|reserve|reserves|b\s?team|ii\s+team)\b|"
    r"молодеж|молодёж|женщин|женск|девуш|юнош|юниор|резерв|академ|дубл",
    re.IGNORECASE,
)

def is_eligible_event(event: dict) -> bool:
    text = " ".join(str(event.get(k) or "") for k in ("league", "home_name", "away_name"))
    if EXCLUDED_PATTERNS.search(text):
        return False
    if event.get("league_tier") not in (1, 2, 3):
        return False
    sources = {str(x).strip().lower() for x in event.get("sources_found", [])}
    books = {str(x).strip().lower() for x in event.get("bookmakers_found", [])}
    # Strict cross-source/bookmaker confirmation is intentionally fail-closed.
    return REQUIRED_SOURCES.issubset(sources) and bool(books & ALLOWED_BOOKMAKERS)

def _start(value):
    if isinstance(value, str):
        try:
            value = datetime.fromisoformat(value.replace("Z", "+00:00"))
        except ValueError:
            value = None
    if value is None:
        return datetime.max.replace(tzinfo=timezone.utc)
    if value.tzinfo is None:
        return value.replace(tzinfo=timezone.utc)
    return value

def sort_events(events: list[dict]) -> list[dict]:
    # Sort country alphabetically (Unicode casefold), then kickoff time.
    return sorted(events, key=lambda e: (
        str(e.get("country") or "").casefold(),
        _start(e.get("start_time")),
        int(e.get("league_tier") or 99),
        str(e.get("league") or "").casefold(),
    ))
