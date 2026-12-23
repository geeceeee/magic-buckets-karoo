package dev.magicbuckets

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ParseDayTest {
    private val noInfo = JSONObject("{}")

    @Test fun v2DailySummaryToday() {
        val t = JSONObject(
            """{"days":[
              {"date":"2026-12-05","today":false,"daily":{"total":90,"low":80,"high":8,"peak":2}},
              {"date":"2026-12-06","today":true,
               "daily":{"total":160,"low":151,"high":7,"peak":2},
               "completed":{"total":65.8,"low":65.1,"high":0.6,"peak":0.1},
               "remaining":{"total":94.2,"low":85.9,"high":6.4,"peak":1.9}}]}""",
        )
        val d = XertClient.parseDay(t, noInfo)
        assertEquals(Xss(151.0, 7.0, 2.0), d.daily)
        assertEquals(Xss(65.1, 0.6, 0.1), d.completed)
        assertEquals(85.9, d.remaining.low, 1e-9)
    }

    @Test fun v1FieldNamesAndMissingRemaining() {
        val t = JSONObject(
            """{"days":[{"today":true,"daily":{"xss":20,"xlss":15,"xhss":4,"xpss":1},
              "completed":{"xss":5,"xlss":5,"xhss":0,"xpss":0}}]}""",
        )
        val d = XertClient.parseDay(t, noInfo)
        assertEquals(Xss(15.0, 4.0, 1.0), d.daily)
        assertEquals(Xss(10.0, 4.0, 1.0), d.remaining)
    }

    @Test fun fallsBackToTrainingInfoRemaining() {
        val info = JSONObject("""{"target_xss":{"low":40,"high":10,"peak":2.5,"total":52.5}}""")
        val d = XertClient.parseDay(JSONObject("{}"), info)
        assertEquals(Xss(40.0, 10.0, 2.5), d.daily)
        assertEquals(Xss(), d.completed)
    }

    @Test fun anotherDaysEntryIsNeverUsedAsToday() {
        val t = JSONObject("""{"days":[null,{"today":false,"daily":{"low":80,"high":8,"peak":2},"completed":{"low":70}}]}""")
        val info = JSONObject("""{"target_xss":{"low":40,"high":10,"peak":2.5}}""")
        val d = XertClient.parseDay(t, info)
        assertEquals(Xss(40.0, 10.0, 2.5), d.daily)
        assertEquals(false, d.completedKnown)
    }
}
