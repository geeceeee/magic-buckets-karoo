package dev.magicbuckets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BucketTest {
    @Test fun noTargetIsFullWithoutATick() {
        for (done in listOf(0.0, 3.0)) {
            assertEquals(1.0, Bucket(0.0, done).fill, 0.0)
            assertFalse(Bucket(0.0, done).complete)
        }
    }

    @Test fun fillsTowardsTheTarget() {
        assertEquals(0.0, Bucket(90.0, 0.0).fill, 0.0)
        assertEquals(0.5, Bucket(90.0, 45.0).fill, 1e-9)
        assertFalse(Bucket(162.0, 161.9).complete)
    }

    @Test fun staysFullPastTheTarget() {
        assertEquals(1.0, Bucket(90.0, 100.0).fill, 0.0)
        assertTrue(Bucket(90.0, 90.0).complete)
    }
}
