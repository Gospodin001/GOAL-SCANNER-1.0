# GOAL SCANNER OVER 2.0

Android application for automatically screening upcoming matches for Over (ТБ) totals.

## Included in this build
- Four sports only: football, ice hockey, basketball and handball.
- No server address field and no user API key.
- Reads the public Live2Sport API directly from Android.
- Loads the current day and the next three calendar days.
- Filters obvious women's, youth, reserve and academy competitions and does not misuse the provider's `league_tier` competition-weight field as a division number.
- Shows provider forecast total and preliminary Over probabilities at sport-specific reference lines.
- HIGH toggle uses a 70% model threshold; it is explicitly labelled preliminary and is not historically calibrated.
- Local cache is shown with a stale-data warning when a fresh request fails.
- No invented fixtures, bookmaker total odds or expected value.

## Data source and limits
Live2Sport public API: https://live2sport.com/sports-api.php

The provider documents a free personal/research feed without an API key, a rolling date window and a rate limit of one request every five seconds. The app makes four sequential requests (one per calendar day), so a full scan can take about 16 seconds. The provider's current terms and limits may change.

The feed's forecast is the provider's model output. The app derives preliminary Over-line estimates from its predicted score using a logistic approximation; this is not a validated or historically calibrated probability model. The provider's `model_prob_pct` is a match-outcome probability, not a totals probability, and is not repurposed as one. Historical team form, head-to-head calibration and bookmaker Over odds are not included in this build. Do not treat HIGH as a guarantee or as a verified 70% hit rate.

## Build APK
GitHub Actions workflow: .github/workflows/android.yml

Run the workflow manually or push a change under android/. Download the GOAL-SCANNER-1.0-debug-APK artifact after a successful run.

## Android
Open the android directory in Android Studio. The app uses Android's internet permission and makes HTTPS requests directly to the provider. No separate backend is required.
