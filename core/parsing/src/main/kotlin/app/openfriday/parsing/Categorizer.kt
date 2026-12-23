package app.openfriday.parsing

/** Default categories. [isSpending] false means it does not count towards spending totals. */
enum class DefaultCategory(val label: String, val isSpending: Boolean, val icon: String, val colour: Long) {
    FOOD("Food", true, "restaurant", 0xFFE57373),
    GROCERIES("Groceries", true, "local_grocery_store", 0xFF81C784),
    TRANSPORT("Transport", true, "directions_car", 0xFF64B5F6),
    FUEL("Fuel", true, "local_gas_station", 0xFFFFB74D),
    SHOPPING("Shopping", true, "shopping_bag", 0xFFBA68C8),
    BILLS("Bills and utilities", true, "receipt_long", 0xFF4DB6AC),
    RENT("Rent", true, "home", 0xFFA1887F),
    EMI("EMI and loans", true, "account_balance", 0xFF90A4AE),
    HEALTH("Health", true, "medical_services", 0xFFF06292),
    ENTERTAINMENT("Entertainment", true, "movie", 0xFF9575CD),
    TRAVEL("Travel", true, "flight", 0xFF4FC3F7),
    EDUCATION("Education", true, "school", 0xFFAED581),
    INVESTMENTS("Investments", false, "trending_up", 0xFF26A69A),
    TRANSFERS("Transfers", false, "swap_horiz", 0xFF78909C),
    INCOME("Income", false, "payments", 0xFF66BB6A),
    OTHER("Other", true, "category", 0xFFBDBDBD),
}

/** A rule that maps a merchant key, UPI ID or keyword to a category. */
data class CategoryRule(
    val matchType: MatchType,
    val pattern: String,
    val categoryName: String,
    val learned: Boolean,
    val markTransfer: Boolean = false,
) {
    enum class MatchType { MERCHANT, UPI_ID, KEYWORD }
}

data class CategoryDecision(val categoryName: String, val isTransfer: Boolean, val fromRule: CategoryRule?)

/**
 * Picks a category: learned rules from the user's corrections first, then built-in keyword rules.
 */
class Categorizer(private val learnedRules: List<CategoryRule>) {

    fun categorize(counterparty: String?, upiId: String?, direction: Direction, selfTransferHint: Boolean): CategoryDecision {
        val name = MerchantNormalizer.displayName(counterparty, upiId)
        val key = name?.let(MerchantNormalizer::key).orEmpty()
        val haystack = listOfNotNull(counterparty, upiId, name).joinToString(" ").lowercase()

        // Learned rules: exact merchant, then UPI ID, then keyword.
        learnedRules.sortedBy { it.matchType.ordinal }.forEach { rule ->
            val hit = when (rule.matchType) {
                CategoryRule.MatchType.MERCHANT -> key.isNotEmpty() && key == rule.pattern
                CategoryRule.MatchType.UPI_ID -> upiId != null && upiId.equals(rule.pattern, ignoreCase = true)
                CategoryRule.MatchType.KEYWORD -> haystack.contains(rule.pattern.lowercase())
            }
            if (hit) return CategoryDecision(rule.categoryName, rule.markTransfer, rule)
        }

        if (selfTransferHint) return CategoryDecision(DefaultCategory.TRANSFERS.label, true, null)

        builtIn.firstOrNull { (words, _) -> words.any { haystack.contains(it) } }?.let { (_, cat) ->
            val transfer = cat == DefaultCategory.TRANSFERS
            if (direction == Direction.CREDIT && cat != DefaultCategory.TRANSFERS && cat != DefaultCategory.INVESTMENTS) {
                // A credit from a shop is a refund: keep the shop's category so it offsets spending.
                return CategoryDecision(cat.label, false, null)
            }
            return CategoryDecision(cat.label, transfer, null)
        }
        return if (direction == Direction.CREDIT) {
            CategoryDecision(DefaultCategory.INCOME.label, false, null)
        } else {
            CategoryDecision(DefaultCategory.OTHER.label, false, null)
        }
    }

    companion object {
        val builtIn: List<Pair<List<String>, DefaultCategory>> = listOf(
            listOf("credit card", "cc bill", "card bill") to DefaultCategory.TRANSFERS,
            listOf("zerodha", "groww", "indmoney", "upstox", "kuvera", "mutual fund", "bse ltd", "nse clearing",
                "iccl", "indian clearing", "sip ", "cams", "kfin", "coindcx", "wazirx", "coinswitch", "augmont",
                "safegold", "mmtc") to DefaultCategory.INVESTMENTS,
            listOf("swiggy", "zomato", "eatsure", "domino", "mcdonald", "kfc", "pizza", "starbucks", "cafe",
                "restaurant", "burger", "biryani", "chaayos", "haldiram", "dunzo") to DefaultCategory.FOOD,
            listOf("bigbasket", "blinkit", "zepto", "instamart", "dmart", "avenue supermart", "jiomart",
                "reliance fresh", "more retail", "spencer", "nature's basket", "grofers", "milkbasket",
                "country delight", "supermarket", "kirana") to DefaultCategory.GROCERIES,
            listOf("uber", "ola", "rapido", "namma yatri", "metro", "irctc", "redbus", "fastag", "parking",
                "bmtc", "best ", "auto ") to DefaultCategory.TRANSPORT,
            listOf("petrol", "hpcl", "iocl", "indian oil", "bpcl", "bharat petroleum", "hindustan petroleum",
                "shell", "fuel", "nayara") to DefaultCategory.FUEL,
            listOf("netflix", "hotstar", "jiocinema", "prime video", "spotify", "bookmyshow", "pvr", "inox",
                "youtube", "sonyliv", "zee5", "steam", "playstation", "district") to DefaultCategory.ENTERTAINMENT,
            listOf("amazon", "flipkart", "myntra", "ajio", "meesho", "nykaa", "tata cliq", "croma",
                "reliance digital", "decathlon", "ikea", "lenskart", "firstcry") to DefaultCategory.SHOPPING,
            listOf("electricity", "bescom", "tneb", "msedcl", "tata power", "adani", "bses", "kseb", "water",
                "gas", "airtel", "jio", "vodafone", " vi ", "bsnl", "act fibernet", "broadband", "dth", "tata play",
                "recharge", "insurance", "lic") to DefaultCategory.BILLS,
            listOf("apollo", "pharmeasy", "1mg", "netmeds", "medplus", "hospital", "clinic", "pharmacy",
                "diagnostic", "practo", "cult", "gym") to DefaultCategory.HEALTH,
            listOf("makemytrip", "goibibo", "cleartrip", "yatra", "indigo", "air india", "akasa", "spicejet",
                "vistara", "oyo", "airbnb", "booking.com", "agoda", "ixigo") to DefaultCategory.TRAVEL,
            listOf("school", "college", "university", "udemy", "coursera", "byju", "unacademy", "fees")
                to DefaultCategory.EDUCATION,
            listOf("emi", "loan", "bajaj fin", "home credit", "nach") to DefaultCategory.EMI,
            listOf("rent", "nobroker", "nestaway", "society maintenance") to DefaultCategory.RENT,
            listOf("credit card payment", "cc payment", "billdesk cc", "cred club", "cred ") to DefaultCategory.TRANSFERS,
        )
    }
}
