package com.polemarxos.routercaptain.core

import org.w3c.dom.Element
import org.w3c.dom.Node
import javax.xml.parsers.DocumentBuilderFactory

/** The FRITZ!Box answered with an error of its own (UPnP error code). */
class BoxError(val code: Int, val text: String) : Exception("$code $text")

/** One service from tr64desc.xml. */
data class Service(val type: String, val control: String)

data class BoxInfo(val name: String, val model: String, val udn: String, val services: List<Service>) {
    /** `WLANConfiguration:2` etc. — the short name after `:service:`. */
    fun find(shortName: String): Service? = services.firstOrNull { it.type.substringAfter(":service:") == shortName }
}

object Soap {
    fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun request(type: String, action: String, args: List<Pair<String, String>>, token: String? = null): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>")
        append("<s:Envelope s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\" xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\">")
        if (token != null) append("<s:Header><avm:token xmlns:avm=\"avm.de\" s:mustUnderstand=\"1\">").append(escape(token)).append("</avm:token></s:Header>")
        append("<s:Body><u:").append(action).append(" xmlns:u=\"").append(type).append("\">")
        args.forEach { (k, v) -> append('<').append(k).append('>').append(escape(v)).append("</").append(k).append('>') }
        append("</u:").append(action).append("></s:Body></s:Envelope>")
    }

    /** All `New…` values of a response. */
    fun values(xml: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        walk(parse(xml)) { e -> if (local(e).startsWith("New") && elements(e).isEmpty()) out[local(e)] = e.textContent.trim() }
        return out
    }

    fun fault(xml: String): BoxError? = runCatching {
        var code: Int? = null
        var text = ""
        walk(parse(xml)) { e ->
            when (local(e)) {
                "errorCode" -> code = e.textContent.trim().toIntOrNull()
                "errorDescription" -> text = e.textContent.trim()
            }
        }
        code?.let { BoxError(it, text) }
    }.getOrNull()

    fun describe(xml: String): BoxInfo {
        val root = parse(xml)
        var name = ""
        var model = ""
        var udn = ""
        val services = ArrayList<Service>()
        walk(root) { e ->
            when (local(e)) {
                "friendlyName" -> if (name.isEmpty()) name = e.textContent.trim()
                "modelName" -> if (model.isEmpty()) model = e.textContent.trim()
                "UDN" -> if (udn.isEmpty()) udn = e.textContent.trim()
                "service" -> {
                    val f = elements(e).associate { local(it) to it.textContent.trim() }
                    val type = f["serviceType"]
                    val url = f["controlURL"]
                    if (type != null && url != null) services += Service(type, if (url.startsWith("/")) url else "/$url")
                }
            }
        }
        return BoxInfo(name.ifBlank { model }, model, udn, services)
    }

    /** `<List><Username last_user="1">fritz1234</Username>…` → the name the box itself would offer. */
    fun defaultUser(listXml: String): String? = runCatching {
        var last: String? = null
        var first: String? = null
        walk(parse(listXml)) { e ->
            if (local(e) == "Username") {
                val n = e.textContent.trim()
                if (first == null) first = n
                if (e.getAttribute("last_user") == "1") last = n
            }
        }
        (last ?: first)?.ifBlank { null }
    }.getOrNull()

    fun parse(xml: String): Element {
        val text = xml.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        // The box never sends a DOCTYPE; refusing it keeps out XML entity tricks.
        require(!text.contains("<!DOCTYPE", true)) { "DOCTYPE" }
        val f = DocumentBuilderFactory.newInstance()
        return f.newDocumentBuilder().parse(text.toByteArray(Charsets.UTF_8).inputStream()).documentElement
    }

    fun elements(e: Element): List<Element> {
        val out = ArrayList<Element>()
        val c = e.childNodes
        for (i in 0 until c.length) if (c.item(i).nodeType == Node.ELEMENT_NODE) out += c.item(i) as Element
        return out
    }

    fun local(e: Element): String = e.tagName.substringAfter(':')

    private fun walk(e: Element, f: (Element) -> Unit) {
        f(e)
        elements(e).forEach { walk(it, f) }
    }
}
