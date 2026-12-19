package app.openfriday.parsing

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/**
 * Sorts mails into the few kinds Friday cares about: parcels, trips, bills and to-dos.
 * Only the fields shown here are kept; the mail text itself is dropped.
 */
object InboxSorter {
    enum class Kind { PARCEL, TRIP, BILL, TODO }
    enum class ParcelStatus(val label: String) { ORDERED("Ordered"), SHIPPED("Shipped"), OUT_FOR_DELIVERY("Out for delivery"), DELIVERED("Delivered"), CANCELLED("Cancelled") }
    enum class TripType { FLIGHT, TRAIN, BUS, HOTEL }

    data class Item(
        val kind: Kind,
        val title: String,
        val source: String,
        val receivedAt: Long,
        /** Order id, PNR or booking id: the key that ties later mails to the same parcel or trip. */
        val ref: String? = null,
        val status: ParcelStatus? = null,
        val tripType: TripType? = null,
        /** Delivery date, journey or check-in date, or a bill's due date. */
        val date: LocalDate? = null,
        val time: LocalTime? = null,
        val from: String? = null,
        val to: String? = null,
        val amountPaise: Long? = null,
    )

    /** Gmail search for mails worth sorting. */
    const val GMAIL_QUERY = "-category:promotions -category:social -category:forums " +
        "(subject:(order OR shipped OR dispatched OR delivered OR delivery OR \"out for delivery\" OR arriving OR " +
        "bill OR statement OR due OR booking OR booked OR PNR OR ticket OR itinerary OR \"e-ticket\" OR reservation OR " +
        "\"action required\" OR \"action needed\" OR verify OR renew OR renewal OR expires OR expiring OR reminder OR KYC))"

    private val shops = linkedMapOf(
        "amazon" to "Amazon", "flipkart" to "Flipkart", "myntra" to "Myntra", "meesho" to "Meesho", "ajio" to "AJIO",
        "nykaa" to "Nykaa", "tatacliq" to "Tata CLiQ", "croma" to "Croma", "reliancedigital" to "Reliance Digital",
        "jiomart" to "JioMart", "bigbasket" to "BigBasket", "firstcry" to "FirstCry", "decathlon" to "Decathlon",
        "lenskart" to "Lenskart", "pepperfry" to "Pepperfry", "ikea" to "IKEA", "apple" to "Apple", "samsung" to "Samsung",
        "delhivery" to "Delhivery", "bluedart" to "Blue Dart", "ekart" to "Ekart", "shadowfax" to "Shadowfax", "xpressbees" to "Xpressbees", "dtdc" to "DTDC",
    )
    private val airlines = linkedMapOf(
        "goindigo" to "IndiGo", "indigo" to "IndiGo", "airindia" to "Air India", "akasaair" to "Akasa Air", "spicejet" to "SpiceJet",
        "airindiaexpress" to "Air India Express", "emirates" to "Emirates", "qatarairways" to "Qatar Airways", "singaporeair" to "Singapore Airlines",
    )
    private val agents = linkedMapOf(
        "makemytrip" to "MakeMyTrip", "cleartrip" to "Cleartrip", "goibibo" to "Goibibo", "ixigo" to "ixigo", "easemytrip" to "EaseMyTrip",
        "yatra" to "Yatra", "booking.com" to "Booking.com", "agoda" to "Agoda", "airbnb" to "Airbnb", "oyo" to "OYO", "redbus" to "redBus",
        "abhibus" to "AbhiBus", "irctc" to "IRCTC", "confirmtkt" to "ConfirmTkt", "trainman" to "Trainman", "expedia" to "Expedia", "tajhotels" to "Taj",
    )

    private val promo = Regex("""(?i)\b(sale|% off|offer|deal of|coupon|cashback up to|flat \d+|win |hurry|last chance|recommended for you|wishlist|price drop|newsletter|webinar)\b""")

    fun classify(from: String, subject: String?, body: String, receivedAt: Long, zone: ZoneId = ZoneId.of("Asia/Kolkata")): Item? {
        val subj = subject.orEmpty().trim()
        val text = clean(body)
        val sender = from.lowercase()
        val received = java.time.Instant.ofEpochMilli(receivedAt).atZone(zone).toLocalDate()
        if (promo.containsMatchIn(subj) && !Regex("(?i)order|shipped|delivered|pnr|booking").containsMatchIn(subj)) return null

        trip(sender, subj, text, receivedAt, received)?.let { return it }
        parcel(sender, subj, text, receivedAt, received)?.let { return it }
        bill(from, subj, text, receivedAt, received)?.let { return it }
        todo(from, subj, receivedAt)?.let { return it }
        return null
    }

    // ---------------------------------------------------------------- parcels

    private val amazonOrder = Regex("""\b(\d{3}-\d{7}-\d{7})\b""")
    private val flipkartOrder = Regex("""\b(OD\d{12,20})\b""")
    private val genericOrder = Regex("""(?i)order\s*(?:id|no\.?|number|#)\s*[:#]?\s*([A-Z0-9-]{6,24})""")
    private val awb = Regex("""(?i)(?:awb|tracking (?:id|number|no\.?))\s*[:#]?\s*([A-Z0-9]{8,22})""")

    private fun parcel(sender: String, subj: String, text: String, at: Long, received: LocalDate): Item? {
        val shop = shops.entries.firstOrNull { sender.contains(it.key) }?.value ?: return null
        val s = subj.lowercase()
        val status = when {
            Regex("""\bout for delivery\b""").containsMatchIn(s) -> ParcelStatus.OUT_FOR_DELIVERY
            Regex("""\bdelivered\b""").containsMatchIn(s) && !s.contains("will be delivered") && !s.contains("to be delivered") -> ParcelStatus.DELIVERED
            Regex("""\b(cancelled|canceled)\b""").containsMatchIn(s) -> ParcelStatus.CANCELLED
            Regex("""\b(shipped|dispatched|on the way|in transit|arriving)\b""").containsMatchIn(s) -> ParcelStatus.SHIPPED
            Regex("""\b(ordered|order placed|order confirmed|order confirmation|thank you for (your )?order|your order)\b""").containsMatchIn(s) -> ParcelStatus.ORDERED
            else -> return null
        }
        val ref = amazonOrder.find(text + " " + subj)?.groupValues?.get(1) ?: flipkartOrder.find(text + " " + subj)?.groupValues?.get(1)
            ?: genericOrder.find(text)?.groupValues?.get(1)?.takeIf { it.any(Char::isDigit) }
            ?: awb.find(text)?.groupValues?.get(1)
        val due = Regex("""(?i)(?:arriving|delivery by|deliver(?:ed)? by|expected (?:delivery )?(?:by|on)|estimated delivery[:\s]*|arrives?)\s*(?:on\s*)?((?:today|tomorrow|\w+day,?\s*)?[^.\n|]{0,24})""")
            .find(subj + " " + text)?.groupValues?.get(1)?.let { DateWords.parse(it, received) }
        return Item(Kind.PARCEL, productName(subj, text) ?: "$shop order", shop, at, ref = ref, status = status,
            date = if (status == ParcelStatus.DELIVERED) received else due)
    }

    private fun productName(subj: String, text: String): String? {
        Regex("""["“]([^"”]{3,80})["”]""").find(subj)?.let { return tidy(it.groupValues[1]) }
        Regex("""(?i)(?:shipped|delivered|dispatched|ordered|arriving|cancelled)\s*:\s*(.{3,80}?)(?:\s+and \d+ more|\.\.\.|…|$)""").find(subj)?.let { return tidy(it.groupValues[1]) }
        Regex("""(?i)your (?:order|package) (?:for|of|containing) (.{3,60}?)(?: has| is| was|$)""").find(subj)?.let { return tidy(it.groupValues[1]) }
        Regex("""(?i)(?:item|product)\s*(?:name)?\s*[:]\s*(.{3,60}?)(?:\s{2}|qty|quantity|₹|rs\.?|$)""").find(text)?.let { return tidy(it.groupValues[1]) }
        return null
    }

    // ---------------------------------------------------------------- trips

    private val flightPnr = Regex("""(?i)\bPNR\s*(?:no\.?|number)?\s*[:\-]?\s*([A-Z0-9]{6})\b""")
    private val trainPnr = Regex("""(?i)\bPNR\s*(?:no\.?|number)?\s*[:\-]?\s*(\d{10})\b""")
    private val iata = Regex("""\b([A-Z]{3})\s*(?:-|–|→|to|>)\s*([A-Z]{3})\b""")
    private val cityPair = Regex("""(?i)\b(?:from\s+)?([A-Z][a-zA-Z ]{2,20}?)\s+(?:to|-|–|→)\s+([A-Z][a-zA-Z ]{2,20}?)(?=\s+(?:on|flight|train|bus|for|\d)|[,.|]|$)""")
    private val flightNo = Regex("""\b(6E|AI|QP|SG|IX|UK|EK|QR|SQ|I5)\s?-?\s?(\d{2,4})\b""")
    private val trainNo = Regex("""(?i)train\s*(?:no\.?|number|#)?\s*[:\-]?\s*(\d{5})""")

    private fun trip(sender: String, subj: String, text: String, at: Long, received: LocalDate): Item? {
        val airline = airlines.entries.firstOrNull { sender.contains(it.key) }?.value
        val agent = agents.entries.firstOrNull { sender.contains(it.key) }?.value
        if (airline == null && agent == null) return null
        val all = "$subj\n$text"
        val s = subj.lowercase()
        if (!Regex("""(?i)\b(booking|booked|confirm|e-?ticket|itinerary|pnr|reservation|check-?in|boarding|journey|trip|ticket)\b""").containsMatchIn(s)) return null
        if (Regex("""(?i)\b(cancel+ed|cancellation|refund)\b""").containsMatchIn(s)) return null
        val type = when {
            agent in setOf("IRCTC", "ConfirmTkt", "Trainman") || Regex("""(?i)\btrain\b|irctc|e-?ticket.*\d{10}""").containsMatchIn(all.take(3000)) && trainPnr.containsMatchIn(all) -> TripType.TRAIN
            agent in setOf("redBus", "AbhiBus") || Regex("""(?i)\bbus ticket\b""").containsMatchIn(s) -> TripType.BUS
            agent in setOf("Booking.com", "Agoda", "Airbnb", "OYO", "Taj") || Regex("""(?i)\b(hotel|stay|check-?in date|reservation confirmed)\b""").containsMatchIn(s) && airline == null && !flightNo.containsMatchIn(all) -> TripType.HOTEL
            else -> TripType.FLIGHT
        }
        val source = airline ?: agent!!
        return when (type) {
            TripType.FLIGHT -> {
                val route = iata.find(subj) ?: iata.find(text)
                val fno = flightNo.find(all)?.let { "${it.groupValues[1]} ${it.groupValues[2]}" }
                val date = journeyDate(all, received)
                Item(Kind.TRIP, listOfNotNull(airline ?: "Flight", fno).joinToString(" "), source, at,
                    ref = flightPnr.find(all)?.groupValues?.get(1)?.uppercase()?.takeIf { it.any(Char::isLetter) && it.any(Char::isDigit) || it.all(Char::isLetter) },
                    tripType = type, date = date, time = timeNear(all), from = route?.groupValues?.get(1), to = route?.groupValues?.get(2))
            }
            TripType.TRAIN -> {
                val tno = trainNo.find(all)?.groupValues?.get(1)
                val pair = Regex("""(?i)from\s*[:\-]?\s*([A-Z][A-Za-z ]{2,24}?)\s*(?:\(\w+\))?\s+to\s*[:\-]?\s*([A-Z][A-Za-z ]{2,24}?)(?:\s*\(\w+\))?(?=\s|,|$)""").find(all)
                Item(Kind.TRIP, "Train" + (tno?.let { " $it" } ?: ""), source, at, ref = trainPnr.find(all)?.groupValues?.get(1), tripType = type,
                    date = Regex("""(?i)(?:date of journey|journey date|doj|departure)\s*[:\-]?\s*([^\n|]{6,24})""").find(all)?.groupValues?.get(1)?.let { DateWords.parse(it, received) } ?: journeyDate(all, received),
                    time = timeNear(all), from = pair?.groupValues?.get(1)?.trim()?.let(::tidy), to = pair?.groupValues?.get(2)?.trim()?.let(::tidy))
            }
            TripType.BUS -> {
                val pair = cityPair.find(subj) ?: cityPair.find(text)
                Item(Kind.TRIP, "Bus", source, at, ref = Regex("""(?i)(?:ticket|pnr)\s*(?:no\.?|number)?\s*[:\-]?\s*([A-Z0-9]{6,14})""").find(all)?.groupValues?.get(1),
                    tripType = type, date = journeyDate(all, received), time = timeNear(all), from = pair?.groupValues?.get(1)?.trim(), to = pair?.groupValues?.get(2)?.trim())
            }
            TripType.HOTEL -> {
                val checkIn = Regex("""(?i)check-?in\s*(?:date)?\s*[:\-]?\s*([^\n|]{6,28})""").find(all)?.groupValues?.get(1)?.let { DateWords.parse(it, received) }
                val checkOut = Regex("""(?i)check-?out\s*(?:date)?\s*[:\-]?\s*([^\n|]{6,28})""").find(all)?.groupValues?.get(1)?.let { DateWords.parse(it, received) }
                val hotel = Regex("""(?i)(?:booking (?:is )?confirmed|reservation confirmed|your stay|booking)\s*(?:at|for|:|-)\s*([A-Z][^\n|,]{3,50}?)(?:\s*[,|\-]|\s+(?:on|from|in)\b|$)""").find(subj)?.groupValues?.get(1)
                    ?: Regex("""(?i)hotel\s*(?:name)?\s*[:\-]\s*([^\n|]{3,50})""").find(text)?.groupValues?.get(1)
                Item(Kind.TRIP, hotel?.let(::tidy) ?: "Hotel stay", source, at,
                    ref = Regex("""(?i)(?:booking|confirmation|reservation)\s*(?:id|no\.?|number|#)\s*[:\-]?\s*([A-Z0-9-]{5,20})""").find(all)?.groupValues?.get(1),
                    tripType = type, date = checkIn, to = checkOut?.toString())
            }
        }
    }

    private fun journeyDate(all: String, received: LocalDate): LocalDate? {
        Regex("""(?i)(?:depart(?:ure|s|ing)?|travel date|journey date|date of travel|onward|flight date|date)\s*(?:on)?\s*[:\-]?\s*([^\n|]{6,28})""").find(all)?.groupValues?.get(1)
            ?.let { DateWords.parse(it, received) }?.let { return it }
        return DateWords.findFirst(all.take(4000), received)?.takeIf { !it.isBefore(received) }
    }

    private fun timeNear(all: String): LocalTime? =
        Regex("""(?i)(?:depart(?:ure|s)?|dep\.?|boarding|scheduled)[^\n]{0,30}?\b(\d{1,2}):(\d{2})\s*(am|pm|hrs)?""").find(all)?.let { m ->
            var h = m.groupValues[1].toInt(); val mi = m.groupValues[2].toInt()
            when (m.groupValues[3].lowercase()) { "pm" -> if (h < 12) h += 12; "am" -> if (h == 12) h = 0 }
            if (h in 0..23 && mi in 0..59) LocalTime.of(h, mi) else null
        }

    // ---------------------------------------------------------------- bills and to-dos

    private fun bill(sender: String, subj: String, text: String, at: Long, received: LocalDate): Item? {
        val s = subj.lowercase()
        val isBill = Regex("""\b(bill|statement|invoice|amount due|payment due|due date|due on|due reminder)\b""").containsMatchIn(s)
        if (!isBill) return null
        if (Regex("""\b(paid|payment received|thank you for (your )?payment|receipt|successful)\b""").containsMatchIn(s)) return null
        val all = "$subj\n$text"
        val amount = Regex("""(?i)(?:total amount due|amount due|total due|bill amount|amount payable|payable amount|minimum amount due|total outstanding)\s*[:\-]?\s*(?:rs\.?|inr|₹)\s*([\d,]+(?:\.\d{1,2})?)""").find(all)?.groupValues?.get(1)
            ?: Regex("""(?i)(?:rs\.?|inr|₹)\s*([\d,]+(?:\.\d{1,2})?)""").find(subj)?.groupValues?.get(1)
        val due = Regex("""(?i)(?:payment due date|due date|due on|due by|pay by|last date)\s*[:\-]?\s*(?:is\s*)?([^\n|]{6,24})""").find(all)?.groupValues?.get(1)?.let { DateWords.parse(it, received) }
        if (amount == null && due == null) return null
        return Item(Kind.BILL, tidy(subj.take(70)), senderName(sender), at, amountPaise = amount?.let { Money.parseToPaise(it) }, date = due)
    }

    private fun todo(sender: String, subj: String, at: Long): Item? {
        val s = subj.lowercase()
        if (sender.lowercase().contains("noreply") && Regex("""\b(otp|one time password|verification code|sign-?in|login|new device)\b""").containsMatchIn(s)) return null
        if (!Regex("""\b(action required|action needed|please (?:verify|update|complete|renew|respond|confirm)|complete your kyc|kyc (?:pending|update|expir)|re-?kyc|renew (?:now|your)|renewal (?:due|reminder)|expir(?:es|ing|y) (?:soon|on|in)|will expire|pending (?:action|signature)|sign the document|rsvp)\b""").containsMatchIn(s)) return null
        return Item(Kind.TODO, tidy(subj.take(90)), senderName(sender), at)
    }

    private fun senderName(from: String): String =
        Regex("""^\s*"?([^"<]+?)"?\s*<""").find(from)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
            ?: from.substringAfter('@').substringBefore('.').replaceFirstChar { it.uppercase() }

    private fun tidy(s: String) = s.replace(Regex("""\s+"""), " ").trim().trim('-', ':', ',', '|', '.').trim()

    private fun clean(html: String): String = html
        .replace(Regex("""(?is)<(style|script)[^>]*>.*?</\1>"""), " ")
        .replace(Regex("""(?i)<br\s*/?>|</(p|div|tr|li|h\d)>"""), "\n")
        .replace(Regex("""<[^>]+>"""), " ")
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&#8377;", "₹").replace("&rsquo;", "'").replace("&quot;", "\"")
        .replace(Regex("""[ \t\u00A0]+"""), " ")
        .replace(Regex("""\n\s*\n+"""), "\n")
        .take(20_000)

    /** Merges a new mail into what's known: a later status for the same order or booking replaces the earlier one. */
    fun merge(existing: List<Item>, new: Item): List<Item> {
        val same = existing.indexOfFirst { it.kind == new.kind && it.ref != null && it.ref == new.ref ||
            it.kind == new.kind && new.kind != Kind.PARCEL && it.ref == null && new.ref == null && it.title == new.title && it.source == new.source }
        if (same < 0) return existing + new
        val old = existing[same]
        if (old.receivedAt > new.receivedAt) return existing
        val merged = new.copy(
            title = if (new.title.endsWith(" order") && !old.title.endsWith(" order")) old.title else new.title,
            date = new.date ?: old.date, time = new.time ?: old.time, from = new.from ?: old.from, to = new.to ?: old.to,
            amountPaise = new.amountPaise ?: old.amountPaise,
        )
        return existing.toMutableList().also { it[same] = merged }
    }
}

/** Dates as Indian mails write them: "18 Dec 2026", "Thu, 18 Dec", "18/12/2026", "2026-12-18", "today", "tomorrow", "Friday". */
object DateWords {
    private val months = (1..12).associateBy { java.time.Month.of(it).getDisplayName(TextStyle.SHORT, Locale.ENGLISH).lowercase() }
    private val dmy = Regex("""(?i)\b(\d{1,2})(?:st|nd|rd|th)?[\s\-/.,]*(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\.?[\s\-/.,']*(\d{2,4})?""")
    private val mdy = Regex("""(?i)\b(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\.?\s+(\d{1,2})(?:st|nd|rd|th)?,?\s*(\d{4})?""")
    private val num = Regex("""\b(\d{1,2})[/\-.](\d{1,2})[/\-.](\d{2,4})\b""")
    private val iso = Regex("""\b(20\d{2})-(\d{2})-(\d{2})\b""")
    private val weekday = Regex("""(?i)\b(monday|tuesday|wednesday|thursday|friday|saturday|sunday)\b""")

    fun parse(s: String, ref: LocalDate): LocalDate? {
        val t = s.trim().lowercase()
        if (t.startsWith("today")) return ref
        if (t.startsWith("tomorrow")) return ref.plusDays(1)
        return findFirst(s, ref) ?: weekday.find(t)?.let { m ->
            val dow = java.time.DayOfWeek.valueOf(m.groupValues[1].uppercase())
            var d = ref; while (d.dayOfWeek != dow) d = d.plusDays(1); d
        }
    }

    fun findFirst(s: String, ref: LocalDate): LocalDate? {
        iso.find(s)?.let { m -> return runCatching { LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull() }
        val cands = listOfNotNull(
            dmy.find(s)?.let { m -> m.range.first to build(m.groupValues[1].toInt(), months[m.groupValues[2].lowercase()]!!, m.groupValues[3], ref) },
            mdy.find(s)?.let { m -> m.range.first to build(m.groupValues[2].toInt(), months[m.groupValues[1].lowercase()]!!, m.groupValues[3], ref) },
            num.find(s)?.let { m -> m.range.first to build(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3], ref) },
        )
        return cands.filter { it.second != null }.minByOrNull { it.first }?.second
    }

    private fun build(d: Int, m: Int, y: String, ref: LocalDate): LocalDate? = runCatching {
        val year = when {
            y.isEmpty() -> ref.year
            y.length == 2 -> 2000 + y.toInt()
            else -> y.toInt()
        }
        val date = LocalDate.of(year, m, d)
        // No year written and the date already passed by months: it's next year's.
        if (y.isEmpty() && date.isBefore(ref.minusDays(60))) date.plusYears(1) else date
    }.getOrNull()

}
