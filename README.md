# GOAL SCANNER

Android (Kotlin + Jetpack Compose) + FastAPI backend. This is a runnable starter project, not a hosted service.

## Included in this build
- Russian Android interface; team names are shown as supplied by providers.
- Football, hockey, basketball and handball filters.
- Adult competition filter: excludes obvious women/youth/reserve labels and requires a known tier 1–3.
- Country A–Я / kickoff sorting.
- HIGH-only toggle.
- Poisson totals baseline for football/hockey and normal approximation for basketball/handball.
- Transparent provider status and no fabricated odds, xG, fixtures or probabilities.
- Live2Sport adapter is opt-in and disabled by default until its current API terms and response coverage are verified.
- football-data.org adapter is opt-in and requires a user-provided token; it supplies football competition fixtures only and does not verify bookmakers or Flashscore/AiScore.

## Backend
Python 3.11+
```bash
cd backend
python -m venv .venv
# activate the environment
pip install -r requirements.txt
cp .env.example .env
uvicorn app.main:app --reload --host 0.0.0.0 --port 8000
```
Open `/health`, `/api/v1/sports`, `/api/v1/scan?sport=football`.

Set `FOOTBALL_DATA_TOKEN` only if you have a token and have reviewed the provider's current terms. Set `FOOTBALL_DATA_ENABLED=true` to enable that adapter. Set `LIVE2SPORT_ENABLED=true` only after independently verifying the current API endpoint, terms, rate limits and coverage. The adapter reports provider status; it never claims cross-source or bookmaker confirmation.

## Android
Open the `android` directory in Android Studio and let Gradle sync. The app defaults to `http://10.0.2.2:8000` (Android emulator -> host computer). For a physical phone, replace this with your computer's LAN IP and ensure both devices share Wi-Fi.

## Important data limitations
No included source confirms the same fixture simultaneously on AiScore, Flashscore and Fonbet/Winline/Betcity. The app labels data as unverified unless explicit provider evidence is returned. It does not scrape sites or invent odds. HIGH is a display filter for model confidence only; the baseline is not calibrated and therefore does not currently generate HIGH picks.
