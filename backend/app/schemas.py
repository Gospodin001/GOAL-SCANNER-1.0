from datetime import datetime
from typing import Literal, Optional
from pydantic import BaseModel, Field

Sport = Literal["football", "hockey", "basketball", "handball"]

class Event(BaseModel):
    id: str
    sport: Sport
    league: str = ""
    country: str = ""
    league_tier: Optional[int] = Field(default=None, ge=1, le=3)
    home_name: str
    away_name: str
    start_time: Optional[datetime] = None
    status: str = "scheduled"
    home_score: Optional[float] = None
    away_score: Optional[float] = None
    source: str
    sources_found: list[str] = Field(default_factory=list)
    bookmakers_found: list[str] = Field(default_factory=list)
    fetched_at: datetime
    data_verified: bool = False
    verification_note: str = "Нет подтверждения нескольких источников и букмекеров."

class ScanResponse(BaseModel):
    sport: Sport
    countries: list[str] = Field(default_factory=list)
    events: list[Event] = Field(default_factory=list)
    providers: list[dict] = Field(default_factory=list)
    note: str
