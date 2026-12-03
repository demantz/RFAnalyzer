package com.mantz_it.rfanalyzer.network

/**
 * <h1>RF Analyzer - Remote Host</h1>
 *
 * Module:      RemoteHost.kt
 * Description: What counts as a server address the app connects to (rtl_tcp, KiwiSDR): an IPv4
 *              address or a host name, and a port in 1..65535 - for addresses typed in as for
 *              those taken from a downloaded list.
 *
 * @author Dennis Mantz
 * Copyright (C) 2026 Dennis Mantz
 * License: http://www.gnu.org/licenses/gpl.html GPL version 2 or higher
 */
object RemoteHost {
    private val IPV4 = Regex("^((25[0-5]|2[0-4]\\d|1\\d{2}|[1-9]?\\d)(\\.|$)){4}$")
    private val HOSTNAME = Regex("^(?=.{1,253}\$)([a-zA-Z0-9]([a-zA-Z0-9\\-]{0,61}[a-zA-Z0-9])?\\.)+[a-zA-Z]{2,}\$")

    fun isValidHost(host: String): Boolean = IPV4.matches(host) || HOSTNAME.matches(host)

    fun isValidPort(port: Int): Boolean = port in 1..65535
}
