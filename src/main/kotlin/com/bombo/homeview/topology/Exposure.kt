package com.bombo.homeview.topology

import java.net.InetAddress

/** 포트의 노출 범위 (SPEC 4.3). */
enum class Exposure {
    PUBLIC,
    TAILNET,
    LOCALHOST,
    INTERNAL,
    OTHER,
    ;

    companion object {
        private val publicAddresses = setOf("0.0.0.0", "::", "*")
        private val loopbackV6 = InetAddress.ofLiteral("::1").address
        private val tailnetV6Prefix = InetAddress.ofLiteral("fd7a:115c:a1e0::").address.copyOfRange(0, 6)

        /** 호스트 바인딩 주소로 판정한다. 주소가 없으면 호스트 포트가 없는 INTERNAL이다. */
        fun of(address: String?): Exposure {
            if (address.isNullOrEmpty()) return INTERNAL
            val host = address.substringBefore('%')
            if (host in publicAddresses) return PUBLIC
            val bytes =
                try {
                    InetAddress.ofLiteral(host).address
                } catch (e: IllegalArgumentException) {
                    return OTHER
                }
            return when {
                bytes.size == 4 && bytes[0] == 127.toByte() -> LOCALHOST
                bytes.contentEquals(loopbackV6) -> LOCALHOST
                bytes.size == 4 && bytes[0] == 100.toByte() && (bytes[1].toInt() and 0xC0) == 0x40 -> TAILNET
                bytes.size == 16 && bytes.copyOfRange(0, 6).contentEquals(tailnetV6Prefix) -> TAILNET
                else -> OTHER
            }
        }
    }
}
