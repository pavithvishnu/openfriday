package app.openfriday.parsing

import org.junit.Assert.assertTrue
import org.junit.Test

/** Second batch of real Indian bank and biller SMS wording; names, numbers and digits replaced. D = debit, C = credit, I = ignore. */
class InboxFormats2Test {
    private val samples = listOf(
        Triple("VM-HDFCBK-S", "D", "Toll Paid! Rs.95 for KA01AB1234 At NELAMANGALA TOLL PLAZA On 2026-12-14 10:20:30 Wallet Bal: Rs.455.50 Not you? Visit http://hdfc.bank.in/x HDFC Bank"),
        Triple("VM-HDFCBK-S", "D", "Paid: Rs.120 At: PHOENIX MALL PARKING On: 2026-12-14 10:20:30 Vehicle KA01AB1234 Via HDFC Bank NETC FASTag Bal: Rs 335.50 Reload: http://hdfc.bank.in/x"),
        Triple("VM-HDFCBK-S", "D", "Txn Rs.1499.00 On HDFC Bank Card 5678 At AMAZON PAY On 14-12 Not You? Call 18002586161/SMS BLOCK CC 5678 to 7308080808"),
        Triple("VM-HDFCBK-S", "D", "Rs.60 spent on HDFC Bank Card x5678 at CHAI POINT on 2026-12-14:10:20:30 Avl bal: 120000.50.Not You? Call 18002586161/SMS BLOCK DC 5678 to 7308080808"),
        Triple("VM-HDFCBK-S", "D", "Spent Rs.2500 From HDFC Bank Card x5678 At DMART On 2026-12-14:10:20:30 Bal Rs.117500.50 Not You? Call 18002586161/SMS BLOCK DC 5678 to 7308080808"),
        Triple("VM-HDFCBK-S", "D", "Spent Rs.45000.00 On HDFC Bank Card 5678 At CROMA On 2026-12-14:10:20:30.Not You? To Block+Reissue Call 18002586161/SMS BLOCK CC 5678 to 7308080808"),
        Triple("VM-HDFCBK-S", "D", "Rs.1200.00 spent on HDFC Bank Card x5678 at ZOMATO on 2026-12-14:10:20:30.Not U? To Block & Reissue Call 18002586161/SMS BLOCK CC 5678 to 7308080808"),
        Triple("VM-HDFCBK-S", "D", "UPDATE: INR 25,000.00 debited from HDFC Bank XX4321 on 14-OCT-26. Info: ACH D- ZERODHA BROKING. Avl bal:INR 1,95,000.00"),
        Triple("VM-HDFCBK-S", "D", "HDFC Bank: Rs 14900.00 debited from A/c **4321 towards ACME IPO. Application No. 123456, UMN: abc@hdfcbank If not you, kindly report on 18002586161."),
        Triple("VM-HDFCBK-S", "D", "UPI-Mandate: For Rs. 10000.00 To Indian Clearing Corp Ref 534912345678 Not you? Call 18002586161/ SMS BLOCK UPI to 7308080808 -HDFC Bank"),
        Triple("JM-ICICIT-S", "D", "ICICI Bank Acct XX123 debited for Rs 250.00 on 14-Jul-26; SWIGGY credited. UPI:534912345678. Call 18002662 for dispute. SMS BLOCK 123 to 9215676766."),
        Triple("JM-ICICIT-S", "D", "Rs 299.00 debited from ICICI Bank Savings Account XX123 on 14-Aug-26 towards SPOTIFY Ref No.534912345678"),
        Triple("JM-ICICIT-S", "D", "Rs 199.00 successfully debited from ICICI Bank XX123 on 14-Nov-26 towards NETFLIX. RRN: 534912345678"),
        Triple("JM-ICICIT-S", "D", "Rs 4,999.00 spent on ICICI Bank Card XX1234 on 14-Nov-26 at AMAZON. Avl Lmt: Rs 1,95,000.00. To convert to EMI call 9999999999. Know more about EMI conversion at http://x.co"),
        Triple("AX-CANBNK-S", "D", "CardTxn:A/C XXXX1234 Dr INR 412.00 on 14/12/26 10:20 to BIGBASKET;RRN:123456;Bal INR 45,000.00. If fraud,SMS SUSPECT to 56161/dial 1930-Canara Bank"),
        Triple("AX-CANBNK-S", "D", "An amount of INR 500.00 has been DEBITED to your a/c XXX123 on 14/12/2026 towards LIC PREMIUM. Total Avail. bal INR 9,500.00. - Canara Bank"),
        Triple("VM-PLUXEE-S", "D", "Rs. 145.50 spent from Pluxee Meal wallet, card no.xx1234 on 14-12-2026 10:20:30 at CAFE COFFEE DAY. Avl bal Rs.54.50. Not you call 18002100800"),
        Triple("VM-HDFCBK-S", "C", "Credit Alert! Rs.500.00 credited to HDFC Bank A/c XX4321 on 14-12-26 from VPA ravi@okaxis (UPI 534912345678)"),
        Triple("AX-CANBNK-S", "C", "Your a/c XXXX1234 CREDITED with INR 1,000.00 on 14/12/2026. Avail.bal INR 46,000.00. - Canara Bank"),
        Triple("VM-PLUXEE-S", "C", "Your Pluxee Card has been successfully credited with Rs.2200 towards Meal Allowance. Your current Meal Wallet balance is Rs.2254.50."),
        Triple("VM-PLUXEE-S", "C", "Your Pluxee Card xx1234 has been credited with INR 45.50 on Fri Oct 10 2026 10:20:30as a reversal against a previous transaction on Oct 09,2026 10:20:30."),
        Triple("VM-HDFCBK-S", "C", "Your HDFC Bank VISA FOOD CNTL CARD Card ending with XXXX1234 has been reloaded with INR 2200.00 on 01-NOV-26 10:20 PM. Post Reload Card Bal is INR 2250.00."),
        Triple("VM-ICICIT-S", "T", "Dear Customer, thank you for your payment of INR 9,999.00 towards ICICI Bank Credit Card Account XX1234 through Auto Debit from Account XX123 on 14-Aug-26"),
        Triple("VM-SBICRD-S", "I", "Dear SBI Cardholder, payment of Rs. 4500.00 for your SBI Credit Card has been successfully processed. ref no : ABC123."),
        Triple("VM-JIOPAY-S", "I", "Dear Customer, Payment of Rs. 1178.82 for your JioHome connection with JioFixedVoice Number +918012345678 through UPI Payments has been received on 14-Dec-26. Thank you."),
        Triple("VM-AIRBIL-S", "I", "Hi RAVI, we have received payment of Rs. 599.00 for your Airtel mobile 9876543210. Thank you."),
        Triple("VM-AIRTEL-S", "I", "Hi, a payment of Rs. 599.00 is updated against your Airtel Postpaid 9876543210. Thank you."),
        Triple("VM-ACTFBN-S", "I", "This is a confirmation for receipt of Rs.999 towards ACT account 1234567."),
        Triple("VM-UIICHO-S", "I", "Dear Customer, Received INR 850 Receipt No 12345 on 14/12/2026 for Two Wheeler Vehicle KA01AB1234 Policy 1234567890."),
        Triple("VM-CDSLIN-S", "I", "CDSL: Debit in a/c *12345678 for 10.123-PARAG PARIKH FLEXI CAP on 14AUG"),
        Triple("VM-HDFCBK-S", "I", "TXN DECLINED INR 1200 On HDFC Bank Prepaid Card 1234 at ZOMATO. Reason: Tap and Pay usage disabled"),
        Triple("VM-HDFCBK-S", "I", "Transaction Failed! Of INR 450.00 on HDFC Bank Prepaid Card 1234 at SWIGGY due to insufficient funds"),
        Triple("VM-AIRINF-S", "I", "Payment of Rs. 599.00 via Upi has failed. Please try again."),
        Triple("VM-SWIGGY-S", "I", "Your payment for Swiggy order 12345 of Rs 450 was not completed."),
        Triple("VM-HDFCBK-S", "I", "Mandate Set Rs.5000.00 For Zerodha From HDFC Bank A/c x4321 UMN: abc@hdfcbank"),
        Triple("VM-ICICIT-S", "I", "ICICI Bank Credit Card XX1234 Statement is sent to r***@gmail.com. Total of Rs 12,345.00 or minimum of Rs 620.00 is due by 05-JAN-27."),
        Triple("VM-ACTFBN-S", "I", "Your bill for AUG-26 for ACT account 1234567 is INR 999.0. Pay by 10-SEP-26."),
        Triple("VM-ZOMATO-S", "I", "Your refund of Rs 250 for order 12345 is expected to reach your account in 5-7 days."),
        Triple("VM-AMAZON-S", "I", "Cashback Processing! Rs 50 cashback for your order will be credited within 3 days."),
    )

    @Test fun batch() {
        val bad = mutableListOf<String>()
        for ((sender, exp, body) in samples) {
            val r = SmsParser.parse(sender, body, 0L)
            val t = (r as? SmsParseResult.Transaction)?.tx
            val ok = when (exp) {
                "D" -> t?.direction == Direction.DEBIT && t.amountPaise > 0 && !t.selfTransferHint
                "C" -> t?.direction == Direction.CREDIT && t.amountPaise > 0
                "T" -> t != null && t.selfTransferHint
                else -> r is SmsParseResult.Ignored || r is SmsParseResult.Statement
            }
            if (!ok) bad += "$exp $r | ${body.take(60)}"
            else println("OK $exp ${t?.let { "${it.amountPaise} cp=${it.counterparty} ${it.instrument}" } ?: r} | ${body.take(40)}")
        }
        bad.forEach { println("BAD $it") }
        assertTrue("${bad.size} failing:\n" + bad.joinToString("\n"), bad.isEmpty())
    }
}
