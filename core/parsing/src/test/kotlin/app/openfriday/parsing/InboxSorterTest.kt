package app.openfriday.parsing

import app.openfriday.parsing.InboxSorter.Kind
import app.openfriday.parsing.InboxSorter.ParcelStatus
import app.openfriday.parsing.InboxSorter.TripType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class InboxSorterTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val at = LocalDate.of(2026, 12, 17).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()

    @Test fun amazonShipped() {
        val i = InboxSorter.classify("\"Amazon.in\" <shipment-tracking@amazon.in>", "Shipped: \"boAt Airdopes 141 Bluetooth...\"",
            "<p>Your package is on the way.</p><p>Arriving Friday</p><p>Order # 408-1234567-7654321</p>", at)!!
        assertEquals(Kind.PARCEL, i.kind)
        assertEquals(ParcelStatus.SHIPPED, i.status)
        assertEquals("408-1234567-7654321", i.ref)
        assertEquals(LocalDate.of(2026, 12, 18), i.date)
        assertEquals("boAt Airdopes 141 Bluetooth", i.title)
    }

    @Test fun flipkartOutForDeliveryThenDelivered() {
        val a = InboxSorter.classify("Flipkart <no-reply@nct.flipkart.com>", "Out for Delivery: Your order for Prestige Kettle",
            "Order ID OD432198765432100001 will be delivered today", at)!!
        assertEquals(ParcelStatus.OUT_FOR_DELIVERY, a.status)
        assertEquals("OD432198765432100001", a.ref)
        val b = InboxSorter.classify("Flipkart <no-reply@nct.flipkart.com>", "Delivered: Prestige Kettle",
            "Your order OD432198765432100001 has been delivered", at + 3_600_000)!!
        val merged = InboxSorter.merge(listOf(a), b)
        assertEquals(1, merged.size)
        assertEquals(ParcelStatus.DELIVERED, merged[0].status)
    }

    @Test fun indigoFlight() {
        val i = InboxSorter.classify("IndiGo <reservations@customer.goindigo.in>", "Your IndiGo Itinerary - PNR AB12CD",
            "PNR: AB12CD\nFlight 6E 2134\nBLR - DEL\nDeparture: 24 Dec 2026, 06:15 hrs", at)!!
        assertEquals(Kind.TRIP, i.kind)
        assertEquals(TripType.FLIGHT, i.tripType)
        assertEquals("AB12CD", i.ref)
        assertEquals("BLR", i.from); assertEquals("DEL", i.to)
        assertEquals(LocalDate.of(2026, 12, 24), i.date)
        assertEquals(LocalTime.of(6, 15), i.time)
        assertEquals("IndiGo 6E 2134", i.title)
    }

    @Test fun irctcTrain() {
        val i = InboxSorter.classify("IRCTC <ticketadmin@irctc.co.in>", "Booking Confirmation on IRCTC, Train: 12658, 28-Dec-2026, SL, SBC - MAS",
            "PNR No. : 4521367890\nTrain No. / Name : 12658 / CHENNAI MAIL\nFrom : KSR BENGALURU (SBC) To : MGR CHENNAI CTL (MAS)\nDate of Journey : 28-Dec-2026\nDeparture* 22:40", at)!!
        assertEquals(TripType.TRAIN, i.tripType)
        assertEquals("4521367890", i.ref)
        assertEquals(LocalDate.of(2026, 12, 28), i.date)
        assertEquals("Train 12658", i.title)
    }

    @Test fun hotel() {
        val i = InboxSorter.classify("Booking.com <noreply@booking.com>", "Your booking is confirmed at Sea Breeze Resort",
            "Confirmation number: 4123987650\nCheck-in: Sat 2 Jan 2027\nCheck-out: Mon 4 Jan 2027", at)!!
        assertEquals(TripType.HOTEL, i.tripType)
        assertEquals("Sea Breeze Resort", i.title)
        assertEquals(LocalDate.of(2027, 1, 2), i.date)
    }

    @Test fun billWithDue() {
        val i = InboxSorter.classify("ACT Fibernet <billing@actcorp.in>", "Your ACT Fibernet bill for December",
            "Amount Due: Rs. 1,178.82\nDue Date: 25 Dec 2026", at)!!
        assertEquals(Kind.BILL, i.kind)
        assertEquals(117882L, i.amountPaise)
        assertEquals(LocalDate.of(2026, 12, 25), i.date)
        assertEquals("ACT Fibernet", i.source)
    }

    @Test fun paidBillIgnored() {
        assertNull(InboxSorter.classify("Airtel <ebill@airtel.com>", "Payment received for your bill", "Thank you. Rs 499 received.", at))
    }

    @Test fun todoKyc() {
        val i = InboxSorter.classify("Groww <support@groww.in>", "Action required: complete your KYC", "", at)!!
        assertEquals(Kind.TODO, i.kind)
    }

    @Test fun promoIgnored() {
        assertNull(InboxSorter.classify("Amazon <store-news@amazon.in>", "Great Indian Sale: up to 70% off", "", at))
        assertNull(InboxSorter.classify("Google <no-reply@accounts.google.com>", "Security alert: new sign-in", "", at))
    }

    @Test fun dateWords() {
        val ref = LocalDate.of(2026, 12, 17)
        assertEquals(LocalDate.of(2027, 1, 3), DateWords.parse("Sun, 3 Jan", ref))
        assertEquals(LocalDate.of(2026, 12, 20), DateWords.parse("20/12/2026", ref))
        assertEquals(LocalDate.of(2026, 12, 18), DateWords.parse("tomorrow by 9 PM", ref))
        assertEquals(LocalDate.of(2026, 12, 22), DateWords.parse("December 22, 2026", ref))
    }
}
