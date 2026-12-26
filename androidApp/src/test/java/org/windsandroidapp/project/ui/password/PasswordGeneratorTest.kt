package org.windsandroidapp.project.ui.password

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordGeneratorTest {

    @Test
    fun respectsConfiguredLengthAndCharacterSet() {
        val generated = PasswordGenerator.generate(
            PasswordGenerator.Config(
                length = 32,
                includeLowercase = false,
                includeUppercase = false,
                includeDigits = true,
                includeSpecial = false
            )
        )
        assertEquals(32, generated.length)
        assertTrue(generated.all { it.isDigit() })
    }

    @Test
    fun guaranteesAllEnabledCharacterSetsAppear() {
        val config = PasswordGenerator.Config(
            length = 12,
            includeLowercase = true,
            includeUppercase = true,
            includeDigits = true,
            includeSpecial = true
        )
        repeat(50) {
            val pw = PasswordGenerator.generate(config)
            assertEquals(12, pw.length)
            assertTrue(pw.any { it.isLowerCase() })
            assertTrue(pw.any { it.isUpperCase() })
            assertTrue(pw.any { it.isDigit() })
            assertTrue(pw.any { !it.isLetterOrDigit() })
        }
    }

    @Test
    fun strengthEstimationOrdersWeakAndStrongPasswords() {
        val weak = PasswordGenerator.estimateStrength("1234")
        val strong = PasswordGenerator.estimateStrength("A9#kL2!pQ7@mZ4\$x")
        assertTrue(weak < 0.3f)
        assertTrue(strong >= 0.8f)
    }
}
