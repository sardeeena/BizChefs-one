package com.example

import com.example.domain.model.SupportedCurrency
import com.example.security.AuthorizationGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CurrencyValidationTest {
    @Test
    fun `only currencies with explicit minor unit definitions are accepted`() {
        assertTrue(SupportedCurrency.isValidCurrencyCode("USD"))
        assertTrue(SupportedCurrency.isValidCurrencyCode(" egp "))
        assertTrue(SupportedCurrency.isValidCurrencyCode("KWD"))
        assertTrue(SupportedCurrency.isValidCurrencyCode("JPY"))
        assertFalse(SupportedCurrency.isValidCurrencyCode("CAD"))
        assertFalse(SupportedCurrency.isValidCurrencyCode("XYZ"))
        assertFalse(SupportedCurrency.isValidCurrencyCode("US"))
    }

    @Test
    fun `amount parser uses exact supported currency precision and rejects unknown currencies`() {
        assertEquals(1234L, SupportedCurrency.parseExactMinorUnits("1.234", "KWD").getOrThrow())
        assertEquals(100L, SupportedCurrency.parseExactMinorUnits("100", "JPY").getOrThrow())
        assertTrue(SupportedCurrency.parseExactMinorUnits("1.23", "KWD").isSuccess)
        assertTrue(SupportedCurrency.parseExactMinorUnits("1.234", "USD").isFailure)
        assertTrue(SupportedCurrency.parseExactMinorUnits("1.00", "XYZ").isFailure)
    }

    @Test
    fun `authorization rejects unsupported three letter currencies`() {
        assertEquals("EGP", AuthorizationGuard.normalizeAndValidateCurrency(" egp "))
        assertTrue(runCatching { AuthorizationGuard.normalizeAndValidateCurrency("CAD") }.isFailure)
        assertTrue(runCatching { AuthorizationGuard.normalizeAndValidateCurrency("XYZ") }.isFailure)
    }
}
