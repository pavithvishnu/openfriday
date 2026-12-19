package app.openfriday.parsing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class EpfParserTest {

    @Test fun monthlyCreditSms() {
        val r = EpfParser.parseSms(
            "AD-EPFOHO-S",
            "Dear XXXXXXXX1234, your passbook balance against MHBAN00123450000005678 is Rs. 3,45,678/-. " +
                "Contribution of Rs. 12,345/- for due month May-25 has been received.",
        ) as EpfParser.Balance
        assertEquals("5678", r.key)
        assertEquals(345_678_00L, r.balancePaise)
        assertEquals(12_345_00L, r.contributionPaise)
        assertEquals(YearMonth.of(2025, 5), r.dueMonth)
    }

    @Test fun maskedMemberId() {
        val r = EpfParser.parseSms(
            "JD-EPFOHO-G",
            "Dear XXXXXXXX9999, your passbook balance against PYKRP**************4321 is Rs. 99,999/-. Contribution of Rs. 9,999/- for due month Nov-26 has been received.",
        ) as EpfParser.Balance
        assertEquals("4321", r.key)
        assertEquals(99_999_00L, r.balancePaise)
    }

    @Test fun yearlyInterestSms() {
        val r = EpfParser.parseSms(
            "VA-EPFOHO-S",
            "PF interest of 23456 for 2024-25 credited to your UAN 100123456789 (MHBAN00123450000005678) The CB on 31MAR2025 is 312345 - EPFO",
        ) as EpfParser.Interest
        assertEquals("5678", r.key)
        assertEquals(23_456_00L, r.interestPaise)
        assertEquals(312_345_00L, r.closingPaise)
        assertEquals(LocalDate.of(2025, 3, 31), r.asOf)
    }

    @Test fun ignoresNoticesAndOtherSenders() {
        assertNull(EpfParser.parseSms("AX-EPFOHO-S", "Your Aadhaar Face Authentication (FAT) for UAN 100123456789 is successful."))
        assertNull(EpfParser.parseSms("BH-EPFOHO-S", "Due to database consolidation, your passbook may not be visible for a few days."))
        assertNull(EpfParser.parseSms("AD-HDFCBK-S", "your passbook balance against ABC1234 is Rs. 100/-"))
    }

    private val passbook = """
        Employees' Provident Fund Organisation
        Member Passbook
        Establishment ID/Name MHBAN0012345000 / ACME SOFTWARE PRIVATE LIMITED
        Member ID/Name MHBAN00123450000005678 / TEST MEMBER
        UAN 100123456789
        Wage Month Transaction Date Trans. Type Particulars Wages EPF Wages EPS Employee Share Employer Share Pension
        OB Int. Updated upto 31/03/2024 1,00,000 40,000 20,000
        Mar-2024 15-04-2024 CR Cont. For Due-Month 042024 50,000 15,000 6,000 4,750 1,250
        Total Contributions for the year [ 2024 ] 6,000 4,750 1,250
        Int. Updated upto 31/03/2025 9,000 3,500 0
        Closing Balance as on 31/03/2025 1,15,000 48,250 21,250
        Apr-2025 15-05-2025 CR Cont. For Due-Month 052025 50,000 15,000 6,000 4,750 1,250
        May-2025 15-06-2025 CR Cont. For Due-Month 062025 50,000 15,000 6,000 4,750 1,250
    """.trimIndent()

    @Test fun passbookBalanceIsLastClosingPlusLaterContributions() {
        assertTrue(EpfParser.looksLikePassbook(passbook))
        val p = EpfParser.parsePassbook(passbook)!!
        assertEquals("5678", p.key)
        assertEquals("MHBAN00123450000005678", p.memberId)
        assertEquals("ACME SOFTWARE PRIVATE LIMITED", p.establishment)
        // 1,15,000 + 48,250 + 2 × (6,000 + 4,750)
        assertEquals(184_750_00L, p.balancePaise)
        assertEquals(21_500_00L, p.contributionsPaise)
        assertEquals(LocalDate.of(2025, 6, 30), p.asOf)
    }

    @Test fun passbookWithOnlyOpeningBalance() {
        val p = EpfParser.parsePassbook(
            "Member ID MHBAN00123450000001111 OB Int. Updated upto 31/03/2026 2,00,000 80,000 30,000 " +
                "Cont. For Due-Month 042026 60,000 15,000 7,200 5,950 1,250",
        )!!
        assertEquals("1111", p.key)
        assertEquals(293_150_00L, p.balancePaise)
    }
}
