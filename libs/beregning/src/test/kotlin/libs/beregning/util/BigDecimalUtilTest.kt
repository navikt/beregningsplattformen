package libs.beregning.util

import java.math.BigDecimal

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.should
import libs.beregning.util.TestUtil.beSameValue
import libs.beregning.util.TestUtil.beSameValues

class BigDecimalUtilsTest :
    FunSpec({
        test("Divide with remainder 105/10") {
            val (quotient, remainder) = BigDecimalUtils.divideWithRemainder(BigDecimal("105"), 10)
            quotient should beSameValue(BigDecimal(10))
            remainder should beSameValue(BigDecimal(5))
        }
        test("Divide with remainder, when whole division is possible 105/5") {
            val (quotient, remainder) = BigDecimalUtils.divideWithRemainder(BigDecimal("105"), 5)
            quotient should beSameValue(BigDecimal(21))
            remainder should beSameValue(BigDecimal(0))
        }
        test("Divide with potential repeating decimals remainder 100/3") {
            val (quotient, remainder) = BigDecimalUtils.divideWithRemainder(BigDecimal("100"), 3)
            quotient should beSameValue(BigDecimal(33))
            remainder should beSameValue(BigDecimal(1))
        }
        test("Divide with fractional remainder 100.5/7") {
            val (quotient, remainder) = BigDecimalUtils.divideWithRemainder(BigDecimal("100.5"), 7)
            quotient should beSameValue(BigDecimal(14))
            remainder should beSameValue(BigDecimal("2.5"))
        }
        test("Reverse waterfill easy solution") {
            val list = bigDecimalList(10, 5, 10, 2)
            val remains = BigDecimalUtils.reverseWaterFill(list, BigDecimal("8"))
            remains should beSameValues(bigDecimalList(6, 5, 6, 2))
            (list.sumOf { it } - remains.sumOf { it }) should beSameValue(BigDecimal("8"))
        }
        test("Reverse waterfill remainder drawn from first largest") {
            val list = bigDecimalList(10, 5, 10, 2)
            val remains = BigDecimalUtils.reverseWaterFill(list, BigDecimal("7"))
            remains should beSameValues(bigDecimalList(6, 5, 7, 2))
            (list.sumOf { it } - remains.sumOf { it }) should beSameValue(BigDecimal("7"))
        }
        test("Reverse waterfill in case of fractions") {
            val list = bigDecimalList("10", "10.5", "10", "8")
            val remains = BigDecimalUtils.reverseWaterFill(list, BigDecimal("7"))
            // Confusing result?  The second number absorbs the fraction because it was the highest number. Even though it no longer is
            remains should beSameValues(bigDecimalList("8", "7.5", "8", "8"))
            (list.sumOf { it } - remains.sumOf { it }) should beSameValue(BigDecimal("7"))
        }
        test("Reverse waterfill in case of fractional subtraction") {
            val list = bigDecimalList("10", "10", "10", "8")
            val remains = BigDecimalUtils.reverseWaterFill(list, BigDecimal("4.25"))
            remains should beSameValues(bigDecimalList("8", "8.75", "9", "8"))
            (list.sumOf { it } - remains.sumOf { it }) should beSameValue(BigDecimal("4.25"))
        }
        test("Reverse waterfill in case of fractional subtraction of fractional list") {
            val list = bigDecimalList("10.2", "10.5", "10.7", "8")
            val remains = BigDecimalUtils.reverseWaterFill(list, BigDecimal("4.25"))
            remains should beSameValues(bigDecimalList("9.15", "9", "9", "8"))
            (list.sumOf { it } - remains.sumOf { it }) should beSameValue(BigDecimal("4.25"))
        }
        test("Reverse waterfill throws exception when overdrawn") {
            val list = bigDecimalList(10, 5, 10, 2)
            shouldThrow<IllegalArgumentException> {
                BigDecimalUtils.reverseWaterFill(list, BigDecimal("100"))
            }
        }
    })

fun bigDecimalList(vararg numbers: Int): List<BigDecimal> = numbers.map { BigDecimal(it) }

fun bigDecimalList(vararg strings: String): List<BigDecimal> = strings.map { BigDecimal(it) }
