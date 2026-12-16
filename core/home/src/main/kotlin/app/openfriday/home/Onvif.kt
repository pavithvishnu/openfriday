package app.openfriday.home

import java.security.MessageDigest
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Base64

/**
 * Just enough ONVIF to hear a camera's motion events on the local network (Tapo cameras answer on port 2020):
 * create a pull-point subscription, then long-poll it for messages.
 */
object Onvif {
    fun serviceUrl(ip: String, port: Int = 2020) = "http://$ip:$port/onvif/service"

    fun rtspUrl(ip: String, user: String, pass: String, hd: Boolean): String {
        fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        return "rtsp://${enc(user)}:${enc(pass)}@$ip:554/${if (hd) "stream1" else "stream2"}"
    }

    /** WS-Security UsernameToken with a password digest: Base64(SHA-1(nonce + created + password)). */
    fun security(user: String, pass: String, nonce: ByteArray, created: Instant): String {
        val c = created.truncatedTo(ChronoUnit.SECONDS).toString()
        val sha = MessageDigest.getInstance("SHA-1")
        sha.update(nonce); sha.update(c.toByteArray()); sha.update(pass.toByteArray())
        val digest = Base64.getEncoder().encodeToString(sha.digest())
        val n = Base64.getEncoder().encodeToString(nonce)
        return """<wsse:Security s:mustUnderstand="1" xmlns:wsse="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-secext-1.0.xsd" xmlns:wsu="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-utility-1.0.xsd">""" +
            """<wsse:UsernameToken><wsse:Username>${esc(user)}</wsse:Username>""" +
            """<wsse:Password Type="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-username-token-profile-1.0#PasswordDigest">$digest</wsse:Password>""" +
            """<wsse:Nonce EncodingType="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-soap-message-security-1.0#Base64Binary">$n</wsse:Nonce>""" +
            """<wsu:Created>$c</wsu:Created></wsse:UsernameToken></wsse:Security>"""
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun envelope(security: String, action: String, to: String, body: String) =
        """<?xml version="1.0" encoding="UTF-8"?><s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope" xmlns:a="http://www.w3.org/2005/08/addressing">""" +
            """<s:Header>$security<a:Action s:mustUnderstand="1">$action</a:Action><a:To s:mustUnderstand="1">${esc(to)}</a:To></s:Header>""" +
            """<s:Body xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xmlns:xsd="http://www.w3.org/2001/XMLSchema">$body</s:Body></s:Envelope>"""

    fun createPullPoint(security: String, to: String) = envelope(
        security, "http://www.onvif.org/ver10/events/wsdl/EventPortType/CreatePullPointSubscriptionRequest", to,
        """<CreatePullPointSubscription xmlns="http://www.onvif.org/ver10/events/wsdl"><InitialTerminationTime>PT1H</InitialTerminationTime></CreatePullPointSubscription>""",
    )

    fun pullMessages(security: String, to: String, timeoutSec: Int = 30) = envelope(
        security, "http://www.onvif.org/ver10/events/wsdl/PullPointSubscription/PullMessagesRequest", to,
        """<PullMessages xmlns="http://www.onvif.org/ver10/events/wsdl"><Timeout>PT${timeoutSec}S</Timeout><MessageLimit>10</MessageLimit></PullMessages>""",
    )

    fun unsubscribe(security: String, to: String) = envelope(
        security, "http://docs.oasis-open.org/wsn/bw-2/SubscriptionManager/UnsubscribeRequest", to,
        """<Unsubscribe xmlns="http://docs.oasis-open.org/wsn/b-2"/>""",
    )

    /** The pull point's address from a CreatePullPointSubscription response. */
    fun subscriptionAddress(xml: String): String? =
        Regex("""<(?:\w+:)?SubscriptionReference>[\s\S]*?<(?:\w+:)?Address>\s*([^<\s]+)\s*</(?:\w+:)?Address>""").find(xml)?.groupValues?.get(1)

    /**
     * True when a PullMessages response holds a motion-start event, false for a motion-stop only, null for none.
     * Tapo sends tns1:RuleEngine/CellMotionDetector/Motion with IsMotion; others use VideoSource/MotionAlarm with State.
     */
    fun motion(xml: String): Boolean? {
        val messages = Regex("""<(?:\w+:)?NotificationMessage>([\s\S]*?)</(?:\w+:)?NotificationMessage>""").findAll(xml).map { it.groupValues[1] }.toList()
        var result: Boolean? = null
        for (m in messages) {
            if (!Regex("""(?i)motion|people|person""").containsMatchIn(Regex("""<(?:\w+:)?Topic[^>]*>([^<]*)<""").find(m)?.groupValues?.get(1) ?: "")) continue
            val v = Regex("""<(?:\w+:)?SimpleItem[^>]*Name="(?:IsMotion|State|IsPeople|IsPerson)"[^>]*Value="(true|false)"""").find(m)?.groupValues?.get(1) ?: continue
            if (v == "true") return true
            result = false
        }
        return result
    }
}
