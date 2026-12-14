from app.filters import is_eligible_event, sort_events
from app.models import poisson_over_probability, normal_over_probability, expected_value

def base():
    return {"league":"Premier League","home_name":"Alpha","away_name":"Beta","league_tier":1,
            "sources_found":["aiscore","flashscore"],"bookmakers_found":["fonbet"]}

def test_filter_accepts_strictly_confirmed_adult_tier():
    assert is_eligible_event(base())

def test_filter_rejects_youth_and_unknown_tier():
    youth = base(); youth["league"] = "U21 Youth League"
    assert not is_eligible_event(youth)
    unknown = base(); unknown["league_tier"] = None
    assert not is_eligible_event(unknown)

def test_filter_rejects_missing_bookmaker():
    event = base(); event["bookmakers_found"] = []
    assert not is_eligible_event(event)

def test_sort_country_then_kickoff():
    rows = [{"country":"Poland","start_time":"2026-01-02T12:00:00Z"},
            {"country":"Germany","start_time":"2026-01-02T13:00:00Z"},
            {"country":"Poland","start_time":"2026-01-02T10:00:00Z"}]
    result = sort_events(rows)
    assert [r["country"] for r in result] == ["Germany","Poland","Poland"]
    assert result[1]["start_time"].startswith("2026-01-02T10")

def test_math_functions_are_bounded():
    assert 0 <= poisson_over_probability(2.5, 2.5) <= 1
    assert 0 <= normal_over_probability(150, 12, 145.5) <= 1
    assert abs(expected_value(0.5, 2.2) - 0.1) < 1e-12
