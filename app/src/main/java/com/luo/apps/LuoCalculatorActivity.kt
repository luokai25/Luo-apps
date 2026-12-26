package com.luo.apps

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Backspace
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

private val CalcBackground get() = LuoPalette.background
private val CalcPanel get() = LuoPalette.surface
private val CalcSilver get() = LuoPalette.text
private val CalcMuted get() = LuoPalette.muted
private val CalcBlue get() = LuoPalette.silverHighlight

class LuoCalculatorActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = androidx.compose.material3.darkColorScheme(
                background = CalcBackground,
                surface = CalcPanel,
                primary = CalcBlue,
                onBackground = CalcSilver,
                onSurface = CalcSilver
            )) {
                LuoGlassBackdrop { LuoCalculatorScreen(onClose = ::finish) }
            }
        }
    }
}

@Composable
private fun LuoCalculatorScreen(onClose: () -> Unit) {
    var expression by remember { mutableStateOf("0") }
    var result by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var showHistory by remember { mutableStateOf(false) }
    var justEvaluated by remember { mutableStateOf(false) }
    val history = remember { mutableStateListOf<Pair<String, String>>() }

    fun append(value: String) {
        error = null
        result = null
        val startsNewNumber = justEvaluated && (value.firstOrNull()?.isDigit() == true || value == ".")
        expression = when {
            startsNewNumber -> if (value == ".") "0." else value
            expression == "0" && value !in listOf(".", ")", "%") -> value
            expression == "0" && value == "." -> "0."
            else -> expression + value
        }
        justEvaluated = false
    }

    fun evaluate() {
        runCatching { LuoCalculatorMath.evaluate(expression) }
            .onSuccess { value ->
                val formatted = LuoCalculatorMath.format(value)
                result = formatted
                error = null
                if (history.lastOrNull() != (expression to formatted)) {
                    history.add(0, expression to formatted)
                    if (history.size > 30) history.removeAt(history.lastIndex)
                }
                expression = formatted
                justEvaluated = true
            }
            .onFailure { error = "Check the expression"; result = null }
    }

    val rows = listOf(
        listOf("AC", "(", ")", "÷"),
        listOf("7", "8", "9", "×"),
        listOf("4", "5", "6", "−"),
        listOf("1", "2", "3", "+"),
        listOf("%", "0", ".", "=")
    )

    Column(
        Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Surface(
                modifier = Modifier.size(42.dp).clickable(onClick = onClose),
                shape = CircleShape,
                color = LuoThemeColor(Color(0x22FFFFFF))
            ) { Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.ArrowBack, "Back", tint = CalcSilver) } }
            Column(Modifier.weight(1f).padding(start = 13.dp)) {
                Text("LUO CALCULATOR", color = CalcSilver, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                Text("Precision, without the clutter", color = CalcMuted, fontSize = 11.sp)
            }
            Surface(
                modifier = Modifier.size(42.dp).clickable { showHistory = !showHistory },
                shape = CircleShape,
                color = if (showHistory) LuoThemeColor(Color(0x3383B8FF)) else LuoThemeColor(Color(0x22FFFFFF))
            ) { Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.History, "History", tint = CalcSilver) } }
        }

        Spacer(Modifier.height(22.dp))
        if (showHistory) {
            Text("RECENT CALCULATIONS", color = CalcMuted, fontSize = 10.sp, letterSpacing = 2.sp, modifier = Modifier.padding(bottom = 10.dp))
            if (history.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("Your calculations will appear here.", color = CalcMuted, fontSize = 13.sp)
                }
            } else {
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(history) { item ->
                        Surface(
                            modifier = Modifier.fillMaxWidth().clickable {
                                expression = item.second
                                result = null
                                error = null
                                justEvaluated = true
                                showHistory = false
                            },
                            color = CalcPanel,
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Column(Modifier.padding(15.dp)) {
                                Text(item.first, color = CalcMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(item.second, color = CalcSilver, fontSize = 21.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
            Text(
                "Clear history",
                color = CalcBlue,
                modifier = Modifier.align(Alignment.End).clickable { history.clear() }.padding(12.dp),
                fontSize = 13.sp
            )
        } else {
            Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Bottom, horizontalAlignment = Alignment.End) {
                Text(
                    expression,
                    color = CalcMuted,
                    fontSize = 31.sp,
                    textAlign = TextAlign.End,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                )
                Text(
                    error ?: result ?: " ",
                    color = if (error != null) LuoThemeColor(Color(0xFFFF8A8A)) else CalcSilver,
                    fontSize = if (error != null) 14.sp else 43.sp,
                    fontWeight = FontWeight.Light,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 22.dp)
                )
            }
            rows.forEachIndexed { rowIndex, row ->
                Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { key ->
                        val isOperator = key in listOf("÷", "×", "−", "+", "=")
                        val isUtility = key in listOf("AC", "(", ")", "%")
                        val bg = when {
                            key == "=" -> CalcBlue
                            isOperator -> LuoThemeColor(Color(0xFF28384D))
                            isUtility -> LuoThemeColor(Color(0xFF252B35))
                            else -> CalcPanel
                        }
                        val fg = if (key == "=") LuoThemeColor(Color(0xFF07111E)) else CalcSilver
                        Surface(
                            modifier = Modifier.weight(1f).height(68.dp).clickable {
                                when (key) {
                                    "AC" -> { expression = "0"; result = null; error = null; justEvaluated = false }
                                    "=" -> evaluate()
                                    "⌫" -> { expression = if (expression.length <= 1) "0" else expression.dropLast(1); result = null; error = null }
                                    "÷", "×", "−", "+" -> append(key)
                                    else -> append(key)
                                }
                            },
                            shape = RoundedCornerShape(22.dp),
                            color = bg,
                            tonalElevation = if (key == "=") 3.dp else 0.dp
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(key, color = fg, fontSize = if (key.length > 1) 19.sp else 25.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Surface(
                    modifier = Modifier.size(54.dp).clickable {
                        expression = if (expression.length <= 1) "0" else expression.dropLast(1)
                        result = null
                        error = null
                        justEvaluated = false
                    },
                    shape = CircleShape,
                    color = LuoThemeColor(Color(0xFF252B35))
                ) { Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Backspace, "Delete last character", tint = CalcSilver) } }
            }
        }
    }
}

internal object LuoCalculatorMath {
    private const val MAX_EXPRESSION_LENGTH = 512
    private const val MAX_NESTING_DEPTH = 64
    private val context = MathContext(16, RoundingMode.HALF_EVEN)

    fun evaluate(source: String): BigDecimal {
        require(source.length <= MAX_EXPRESSION_LENGTH) { "Expression is too long" }
        val normalized = source.replace("×", "*").replace("÷", "/").replace("−", "-").replace(" ", "")
        require(normalized.isNotEmpty()) { "Empty expression" }
        val parser = Parser(normalized)
        val value = parser.expression()
        require(parser.atEnd()) { "Unexpected input" }
        return value
    }

    fun format(value: BigDecimal): String {
        val normalized = value.stripTrailingZeros()
        return if (normalized.compareTo(BigDecimal.ZERO) == 0) "0" else normalized.toPlainString()
    }

    private class Parser(private val input: String) {
        private var index = 0
        private var nestingDepth = 0
        fun atEnd() = index == input.length

        fun expression(): BigDecimal {
            var value = term()
            while (peek() == '+' || peek() == '-') {
                val op = input[index++]
                val right = term()
                value = if (op == '+') value.add(right, context) else value.subtract(right, context)
            }
            return value
        }

        private fun term(): BigDecimal {
            var value = factor()
            while (peek() == '*' || peek() == '/') {
                val op = input[index++]
                val right = factor()
                value = if (op == '*') value.multiply(right, context) else {
                    require(right.compareTo(BigDecimal.ZERO) != 0) { "Division by zero" }
                    value.divide(right, context)
                }
            }
            return value
        }

        private fun factor(): BigDecimal {
            nestingDepth++
            require(nestingDepth <= MAX_NESTING_DEPTH) { "Expression nesting is too deep" }
            try {
                var value = when (peek()) {
                    '+' -> { index++; factor() }
                    '-' -> { index++; factor().negate(context) }
                    '(' -> {
                        index++
                        val nested = expression()
                        require(peek() == ')') { "Missing closing parenthesis" }
                        index++
                        nested
                    }
                    else -> number()
                }
                while (peek() == '%') {
                    index++
                    value = value.divide(BigDecimal("100"), context)
                }
                return value
            } finally {
                nestingDepth--
            }
        }

        private fun number(): BigDecimal {
            val start = index
            var decimalSeen = false
            while (index < input.length) {
                val c = input[index]
                if (c.isDigit()) index++
                else if (c == '.' && !decimalSeen) { decimalSeen = true; index++ }
                else break
            }
            require(index > start && input.substring(start, index) != ".") { "Expected number" }
            return BigDecimal(input.substring(start, index), context)
        }

        private fun peek(): Char? = input.getOrNull(index)
    }
}
