package com.luo.apps

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoCalculatorMathTest {
    @Test fun respectsOperatorPrecedence() {
        assertEquals(BigDecimal("14"), LuoCalculatorMath.evaluate("2+3*4").stripTrailingZeros())
    }

    @Test fun evaluatesParenthesesAndUnarySigns() {
        assertTrue(LuoCalculatorMath.evaluate("-(2+3)*2").compareTo(BigDecimal("-10")) == 0)
    }

    @Test fun evaluatesPostfixPercent() {
        assertEquals(BigDecimal("0.25"), LuoCalculatorMath.evaluate("25%").stripTrailingZeros())
    }

    @Test fun dividesWithBoundedPrecision() {
        assertEquals("0.3333333333333333", LuoCalculatorMath.format(LuoCalculatorMath.evaluate("1/3")))
    }

    @Test fun rejectsDivisionByZero() {
        assertThrows(IllegalArgumentException::class.java) { LuoCalculatorMath.evaluate("5/0") }
    }

    @Test fun rejectsIncompleteExpressions() {
        assertThrows(IllegalArgumentException::class.java) { LuoCalculatorMath.evaluate("2+") }
    }

    @Test fun rejectsTrailingGarbage() {
        assertThrows(IllegalArgumentException::class.java) { LuoCalculatorMath.evaluate("2+3abc") }
    }
    @Test fun rejectsExpressionsThatExceedTheInputBudget() {
        assertThrows(IllegalArgumentException::class.java) {
            LuoCalculatorMath.evaluate("1".repeat(513))
        }
    }

    @Test fun rejectsExcessiveParenthesisNestingWithoutStackOverflow() {
        val expression = "(".repeat(100) + "1" + ")".repeat(100)
        assertThrows(IllegalArgumentException::class.java) {
            LuoCalculatorMath.evaluate(expression)
        }
    }
}
