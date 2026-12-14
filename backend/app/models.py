"""Uncalibrated baseline probability functions; not production forecasts."""
from math import erf, exp, sqrt

def poisson_over_probability(expected_total: float, line: float) -> float:
    """P(X > line), using integer total outcomes."""
    if expected_total < 0 or line < 0:
        raise ValueError("expected_total and line must be non-negative")
    threshold = int(line) + 1
    # Stable recurrence avoids factorial overflow for ordinary sports totals.
    p = exp(-expected_total)
    cdf = p
    for k in range(1, threshold):
        p *= expected_total / k
        cdf += p
    return max(0.0, min(1.0, 1.0 - cdf))

def normal_over_probability(mean: float, std_dev: float, line: float) -> float:
    if std_dev <= 0:
        raise ValueError("std_dev must be positive")
    z = (line + 0.5 - mean) / (std_dev * sqrt(2))
    return max(0.0, min(1.0, 0.5 * (1.0 - erf(z))))

def expected_value(probability: float, decimal_odds: float) -> float:
    if not 0 <= probability <= 1 or decimal_odds <= 1:
        raise ValueError("invalid probability or odds")
    return probability * decimal_odds - 1.0
