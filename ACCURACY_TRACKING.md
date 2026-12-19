# Prediction accuracy tracker

This branch adds a persistent prediction ledger to GOAL SCANNER.

## API

- `GET /api/v1/accuracy/summary?sport=football&window=20` — accuracy, last-six record, current correct streak and totals accuracy.
- `GET /api/v1/accuracy/predictions?sport=football&limit=100` — immutable prediction history.
- `POST /api/v1/accuracy/predictions` — save a prediction before kickoff.
- `POST /api/v1/accuracy/predictions/{id}/result` — settle a prediction once the final score is known.

A prediction is unique per sport + event ID. Re-saving it returns HTTP 409; settling it twice also returns HTTP 409. Winner probabilities must sum to 100% (within 1.5 percentage points). Accuracy is calculated only from settled records; pending predictions are excluded.

## Android

The header now has a **ТОЧНОСТЬ** action. It opens the dashboard for the currently selected sport and displays last-six and last-20 accuracy, correct streak, totals accuracy, recorded predictions and pending predictions.

## Important limitation

The current fixture scanner does not yet generate calibrated winner/total probabilities or automatically settle finished matches from its providers. Therefore the dashboard will remain empty until real model outputs are submitted to the prediction API and final scores are submitted to the result API. No sample or fabricated records are inserted. This is tracking infrastructure, not a claim that the model is already 100% accurate.
