package libs.beregning.util

import java.math.BigDecimal

import io.kotest.matchers.Matcher
import io.kotest.matchers.MatcherResult

object TestUtil {
    fun beSameValue(expected: BigDecimal) =
        Matcher<BigDecimal> { actual ->
            MatcherResult(
                actual.compareTo(expected) == 0,
                { "Expected $actual to be equal to $expected" },
                { "Expected $actual to be not equal to $expected" },
            )
        }

    fun beSameValues(expected: List<BigDecimal>) =
        Matcher<List<BigDecimal>> { actual ->
            val same = (actual.size == expected.size) && actual.zip(expected).all { (a, b) -> a.compareTo(b) == 0 }
            MatcherResult(
                same,
                { "Expected $actual to be the equal to $expected" },
                { "Expected $actual to be not equal to $expected" },
            )
        }
}
