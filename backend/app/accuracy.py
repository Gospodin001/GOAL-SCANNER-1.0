"""Persistent prediction ledger and accuracy statistics for GOAL SCANNER.

Predictions are immutable once created. A result is settled only when a final
score is supplied by a trusted fixture provider or an explicit operator action.
"""
import json
import os
import sqlite3
from datetime import datetime, timezone
from pathlib import Path
from typing import Literal, Optional

from fastapi import APIRouter, HTTPException, Query
from pydantic import BaseModel, Field

router = APIRouter(prefix="/api/v1/accuracy", tags=["accuracy"])
DB_PATH = Path(os.getenv("GOAL_SCANNER_DB", "goal_scanner.sqlite3"))
SPORTS = {"football", "hockey", "basketball", "handball"}

def connect():
    db = sqlite3.connect(DB_PATH)
    db.row_factory = sqlite3.Row
    db.execute("""
      CREATE TABLE IF NOT EXISTS predictions (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        sport TEXT NOT NULL, event_id TEXT NOT NULL,
        home_name TEXT NOT NULL, away_name TEXT NOT NULL,
        start_time TEXT, predicted_winner TEXT NOT NULL,
        p_home REAL NOT NULL, p_draw REAL NOT NULL, p_away REAL NOT NULL,
        total_line REAL, predicted_total TEXT, p_over REAL,
        created_at TEXT NOT NULL, settled_at TEXT,
        home_score REAL, away_score REAL, actual_winner TEXT,
        UNIQUE(sport, event_id)
      )
    """)
    db.commit()
    return db

class PredictionIn(BaseModel):
    sport: Literal["football", "hockey", "basketball", "handball"]
    event_id: str = Field(min_length=1, max_length=200)
    home_name: str = Field(min_length=1, max_length=160)
    away_name: str = Field(min_length=1, max_length=160)
    start_time: Optional[datetime] = None
    predicted_winner: Literal["home", "draw", "away"]
    p_home: float = Field(ge=0, le=1)
    p_draw: float = Field(ge=0, le=1)
    p_away: float = Field(ge=0, le=1)
    total_line: Optional[float] = Field(default=None, gt=0)
    predicted_total: Optional[Literal["over", "under"]] = None
    p_over: Optional[float] = Field(default=None, ge=0, le=1)

class ResultIn(BaseModel):
    home_score: float = Field(ge=0)
    away_score: float = Field(ge=0)

def winner(home, away):
    if home > away: return "home"
    if home < away: return "away"
    return "draw"

@router.post("/predictions")
def save_prediction(item: PredictionIn):
    if abs(item.p_home + item.p_draw + item.p_away - 1.0) > 0.015:
        raise HTTPException(422, "Вероятности П1/Х/П2 должны в сумме составлять 100%.")
    if item.sport in {"hockey", "basketball"} and item.p_draw > 0.0001:
        raise HTTPException(422, "Для этого формата ничья должна быть 0%; используйте исход с учётом правил спорта.")
    db = connect()
    try:
        cur = db.execute("""
          INSERT INTO predictions
          (sport,event_id,home_name,away_name,start_time,predicted_winner,
           p_home,p_draw,p_away,total_line,predicted_total,p_over,created_at)
          VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)
        """, (item.sport,item.event_id,item.home_name,item.away_name,
              item.start_time.isoformat() if item.start_time else None,
              item.predicted_winner,item.p_home,item.p_draw,item.p_away,
              item.total_line,item.predicted_total,item.p_over,
              datetime.now(timezone.utc).isoformat()))
        db.commit()
        return {"id":cur.lastrowid,"saved":True,"immutable":True}
    except sqlite3.IntegrityError:
        raise HTTPException(409, "Прогноз для этого матча уже зафиксирован; перезапись запрещена.")
    finally:
        db.close()

@router.post("/predictions/{prediction_id}/result")
def settle_prediction(prediction_id: int, result: ResultIn):
    db = connect()
    try:
        row = db.execute("SELECT * FROM predictions WHERE id=?", (prediction_id,)).fetchone()
        if row is None: raise HTTPException(404, "Прогноз не найден.")
        if row["settled_at"]: raise HTTPException(409, "Результат уже зафиксирован.")
        actual = winner(result.home_score, result.away_score)
        db.execute("""UPDATE predictions SET home_score=?,away_score=?,actual_winner=?,settled_at=?
                      WHERE id=?""",
                   (result.home_score,result.away_score,actual,datetime.now(timezone.utc).isoformat(),prediction_id))
        db.commit()
        return {"settled":True,"correct_winner":actual == row["predicted_winner"],"actual_winner":actual}
    finally:
        db.close()

@router.get("/summary")
def accuracy_summary(sport: Optional[str] = Query(None), window: int = Query(20, ge=1, le=500)):
    if sport and sport not in SPORTS: raise HTTPException(422, "Неизвестный вид спорта.")
    db = connect()
    try:
        where, args = ("WHERE sport=?", [sport]) if sport else ("", [])
        rows = db.execute(f"SELECT * FROM predictions {where} ORDER BY created_at DESC", args).fetchall()
        settled = [r for r in rows if r["settled_at"]]
        recent = settled[:window]
        correct = sum(r["predicted_winner"] == r["actual_winner"] for r in recent)
        # Current streak is based on the latest settled predictions.
        streak = 0
        for r in settled:
            if r["predicted_winner"] != r["actual_winner"]: break
            streak += 1
        def rate(values):
            return round(100 * sum(values) / len(values), 1) if values else None
        total_rows = [r for r in recent if r["predicted_total"] and r["total_line"] is not None]
        over_correct = [((r["home_score"] + r["away_score"]) > r["total_line"]) == (r["predicted_total"] == "over") for r in total_rows]
        return {
          "sport":sport or "all","window":window,"recorded":len(rows),"settled":len(settled),
          "pending":len(rows)-len(settled),"winner_correct":correct,"winner_accuracy_pct":rate([r["predicted_winner"] == r["actual_winner"] for r in recent]),
          "last_6": {"correct":sum(r["predicted_winner"] == r["actual_winner"] for r in settled[:6]),"settled":len(settled[:6]),"accuracy_pct":rate([r["predicted_winner"] == r["actual_winner"] for r in settled[:6]])},
          "current_correct_streak":streak,"totals_accuracy_pct":rate(over_correct),"totals_settled":len(total_rows)
        }
    finally:
        db.close()

@router.get("/predictions")
def prediction_history(sport: Optional[str] = Query(None), limit: int = Query(100, ge=1, le=500)):
    if sport and sport not in SPORTS: raise HTTPException(422, "Неизвестный вид спорта.")
    db = connect()
    try:
        where, args = ("WHERE sport=?", [sport]) if sport else ("", [])
        rows = db.execute(f"SELECT * FROM predictions {where} ORDER BY created_at DESC LIMIT ?", args+[limit]).fetchall()
        return {"items":[dict(r) for r in rows]}
    finally:
        db.close()
