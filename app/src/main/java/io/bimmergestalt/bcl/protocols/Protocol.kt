package io.bimmergestalt.bcl.protocols

import io.bimmergestalt.bcl.client.BclClientTransport
import io.bimmergestalt.bcl.client.ProxyConnectionOpener
import io.bimmergestalt.bcl.server.BclServerTransport
import java.net.ConnectException


interface Protocol {
    fun shutdown()
}
interface DestProtocolFactory {
    @Throws(ConnectException::class)
    fun onConnect(transport: BclClientTransport, opener: ProxyConnectionOpener): Protocol
}
interface DemuxedProtocolFactory {
    @Throws(ConnectException::class)
    fun onConnect(transport: BclServerTransport, opener: ProxyConnectionOpener): Protocol
}