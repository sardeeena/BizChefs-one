package com.example

import com.example.data.local.FinancialRecordEntity
import com.example.data.local.toDomain
import com.example.domain.model.LedgerEntryType
import org.junit.Assert.assertEquals
import org.junit.Test

class LegacyLedgerMappingTest {
    private fun record(entryType: String) = FinancialRecordEntity(
        id = "fin_legacy",
        businessId = "biz_legacy",
        entryType = entryType,
        title = "Historical entry",
        amountCents = 12500L,
        currency = "EGP",
        verifiedSource = "Historical import",
        recordedAt = 1L
    )

    @Test
    fun `historical INCOME remains distinguishable from new REVENUE entries`() {
        assertEquals(LedgerEntryType.LEGACY_INCOME, record("INCOME").toDomain().entryType)
        assertEquals(LedgerEntryType.REVENUE, record("REVENUE").toDomain().entryType)
    }

    @Test
    fun `unrecognized historical entry type is not silently shown as revenue`() {
        assertEquals(LedgerEntryType.LEGACY_UNRECOGNIZED, record("UNEXPECTED_OLD_VALUE").toDomain().entryType)
    }
}
