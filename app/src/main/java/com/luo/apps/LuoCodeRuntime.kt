package com.luo.apps

import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.ClassShutter
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import java.util.concurrent.atomic.AtomicLong

/**
 * Restricted JavaScript runner.
 *
 * Java interop is denied, only safe standard objects are initialized, source and
 * output are bounded, and Rhino instruction observation stops runaway loops.
 * This is defense-in-depth inside the app process, not an OS process sandbox.
 */
internal object LuoCodeRuntime {
    private const val MAX_SOURCE_CHARS = 128_000
    private const val MAX_INSTRUCTIONS = 250_000L
    private const val MAX_OUTPUT_CHARS = 12_000

    fun runJavaScript(source: String): String {
        if (source.length > MAX_SOURCE_CHARS) return "Run refused: source exceeds 128 KB."
        val output = StringBuilder()
        val instructions = AtomicLong(0L)
        val factory = object : ContextFactory() {
            override fun makeContext(): Context {
                return super.makeContext().apply {
                    optimizationLevel = -1
                    languageVersion = Context.VERSION_ES6
                    instructionObserverThreshold = 1_000
                    setClassShutter(ClassShutter { false })
                }
            }

            override fun observeInstructionCount(cx: Context, instructionCount: Int) {
                if (instructions.addAndGet(instructionCount.toLong()) > MAX_INSTRUCTIONS) {
                    throw IllegalStateException("Execution stopped: instruction budget exceeded.")
                }
            }
        }

        return try {
            factory.call { cx ->
                val scope = cx.initSafeStandardObjects()
                val printFunction = object : BaseFunction() {
                    override fun call(cx: Context, scope: Scriptable, thisObj: Scriptable, args: Array<out Any>): Any {
                        if (output.length < MAX_OUTPUT_CHARS) {
                            if (output.isNotEmpty()) output.append('\n')
                            output.append(args.joinToString(" ") { Context.toString(it) }.take(MAX_OUTPUT_CHARS - output.length))
                        }
                        return Context.getUndefinedValue()
                    }
                }
                ScriptableObject.putProperty(scope, "print", printFunction)
                val result = cx.evaluateString(scope, source, "LuoCodeUserScript", 1, null)
                val rendered = if (result == Context.getUndefinedValue()) "" else Context.toString(result)
                if (rendered.isNotBlank() && output.length < MAX_OUTPUT_CHARS) {
                    if (output.isNotEmpty()) output.append('\n')
                    output.append(rendered.take(MAX_OUTPUT_CHARS - output.length))
                }
                if (output.isBlank()) "Executed successfully. No output." else output.toString()
            }
        } catch (error: Throwable) {
            val reason = error.message?.take(240) ?: error.javaClass.simpleName
            if (output.isBlank()) "Execution error: " + reason else output.toString() + "\nExecution error: " + reason
        }
    }
}
