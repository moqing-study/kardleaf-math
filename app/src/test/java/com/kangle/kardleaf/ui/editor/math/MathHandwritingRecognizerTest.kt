package com.kangle.kardleaf.ui.editor.math

import org.junit.Assert.assertEquals
import org.junit.Test

class MathHandwritingRecognizerTest {
    @Test
    fun sanitizeStripsCodeFenceAndDollarDelimiters() {
        assertEquals(
            "a^2+b^2\\le 2ab",
            MathHandwritingRecognizer.sanitizeLatexOutput("```latex\n\$a^2+b^2\\le 2ab\$\n```"),
        )
        assertEquals(
            "a+b\\ge 2\\sqrt{|ab|}",
            MathHandwritingRecognizer.sanitizeLatexOutput("\$\$a+b\\ge 2\\sqrt{|ab|}\$\$"),
        )
        assertEquals(
            "a,b\\in\\mathbb R",
            MathHandwritingRecognizer.sanitizeLatexOutput("\\(a,b\\in\\mathbb R\\)"),
        )
    }
}
