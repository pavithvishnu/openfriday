package app.openfriday.parsing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class RenewalDetectorTest {
    private val today = LocalDate.of(2026, 12, 16)
    private fun renewal(sender: String, body: String) = RenewalDetector.detect(sender, body, today) as? RenewalDetector.Renewal

    @Test fun motorInsuranceExpiry() {
        val r = renewal("VM-HDFCER-S", "Dear Customer, your HDFC ERGO motor insurance policy 2311999999 for vehicle KA01AB1234 expires on 05-Jan-2027. Renew now at https://x.co")!!
        assertEquals("INSURANCE", r.kind)
        assertEquals(LocalDate.of(2027, 1, 5), r.dueDate)
        assertEquals("HDFC ERGO Vehicle insurance KA01AB1234", r.title)
    }

    @Test fun healthPolicyRenewalDueWithPremium() {
        val r = renewal("AX-STARHL-S", "Your Star Health policy 99999 is due for renewal on 20/01/2027. Premium of Rs.18,450 can be paid at starhealth.in")!!
        assertEquals("Star Health Health insurance", r.title)
        assertEquals(LocalDate.of(2027, 1, 20), r.dueDate)
        assertEquals(1_845_000L, r.amountPaise)
    }

    @Test fun pucValidity() {
        val r = renewal("VK-PARIVH-G", "PUC certificate for KA 01 AB 1234 issued. Valid upto 15-06-2027. -Parivahan")!!
        assertEquals("PUC", r.kind)
        assertEquals("PUC KA01AB1234", r.title)
        assertEquals(LocalDate.of(2027, 6, 15), r.dueDate)
    }

    @Test fun serviceDue() {
        val r = renewal("VM-HONDA-S", "Dear customer, your vehicle KA01AB1234 is due for its periodic service on 10 Jan 2027. Book at honda.in")!!
        assertEquals("VEHICLE_SERVICE", r.kind)
        assertEquals(LocalDate.of(2027, 1, 10), r.dueDate)
    }

    @Test fun licence() {
        val r = renewal("VK-PARIVH-G", "Your Driving Licence KA0120150099999 will expire on 01-03-2027. Apply for renewal at parivahan.gov.in")!!
        assertEquals("LICENCE", r.kind)
    }

    @Test fun ignoresCardDuesOffersAndPastDates() {
        assertNull(renewal("VM-HDFCBK-S", "Your HDFC Bank credit card total amount due Rs.5000 is due on 05-01-2027."))
        assertNull(renewal("VM-AMAZON-P", "Your reward points expire on 31-12-2026. Redeem now!"))
        assertNull(renewal("VM-HDFCER-S", "Your policy 99999 expired on 01-12-2026."))
        assertNull(renewal("VM-HDFCBK-S", "Rs.500 debited from a/c 4321 on 14-12-26 to VPA x@upi"))
        assertNull(renewal("VM-LICIND-S", "Your OTP for policy login is 123456"))
    }

    @Test fun fastagLowBalance() {
        val low = RenewalDetector.detect("VM-HDFCBK-S", "Toll Paid! Rs.95 for KA01AB1234 At NELAMANGALA TOLL PLAZA On 2026-12-14 10:20:30 Wallet Bal: Rs.155.50 Not you?", today)
        assertTrue(low is RenewalDetector.LowBalance)
        assertEquals(15_550L, (low as RenewalDetector.LowBalance).balancePaise)
        assertNull(RenewalDetector.detect("VM-HDFCBK-S", "Paid: Rs.120 At: PHOENIX MALL PARKING Via HDFC Bank NETC FASTag Bal: Rs 835.50 Reload: x", today))
    }
}
