# GOAL SCANNER OVER 2.1

Android app for screening upcoming matches for Over (ТБ) totals.

## Features
- Four sports: football, ice hockey, basketball and handball.
- No server address field and no user API key.
- Loads upcoming matches for today and the next three calendar days.
- Filters obvious women's, youth, reserve and academy competitions.
- Downloads and caches finished match results for the latest 30 days, respecting the provider's one-request-per-five-seconds fair-use limit.
- Calculates team form from up to 10 recent completed matches, using at least five matches per team before displaying a model probability.
- Calculates expected total, Over-line estimates, recent head-to-head frequency and Hot Trend when six completed matches contain a provider winner prediction.
- HIGH means at least 70% from the combined historical model; it is not a guarantee.
- Cached fixtures and historical dates are retained locally. Failed requests do not mark missing dates as downloaded.

## Model
The expected total combines each team's recent match totals, recent scoring/conceding averages and the league's recent average. Over estimates combine a logistic total model (65%) with historical Over frequencies (35%); where head-to-head data exists, it contributes 20% of the history component. The app requires at least five recent matches for each team. If data is insufficient, it displays no invented percentage.

Hot Trend is shown only when six recent matches for a team have a recorded provider model_pick; it counts how many of those picks matched the actual result. A 6/6 indicator is descriptive, not a promise of future success.

## Data source and limits
Live2Sport public API: https://live2sport.com/sports-api.php

The public API documents a rolling date window of 30 days back and 14 days forward, a 60-second cache and a maximum of one request every five seconds. The app downloads up to 30 separate historical calendar dates progressively; the first archive fill can take several minutes. Downloaded dates are cached on the device and missing dates are retried on a later app launch.

The provider's model_prob_pct is a match-outcome probability, not a totals probability, and is not reused as one. The API does not supply bookmaker Over odds in this integration. Model estimates are research indicators and require ongoing out-of-sample evaluation; no percentage guarantees a result.

## Build
GitHub Actions workflow: .github/workflows/android.yml. Download the GOAL-SCANNER-1.0-debug-APK artifact after a successful run.
