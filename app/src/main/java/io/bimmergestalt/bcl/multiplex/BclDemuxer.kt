package io.bimmergestalt.bcl.multiplex

import io.bimmergestalt.bcl.BclOutputStream
import io.bimmergestalt.bcl.BclPacket
import io.bimmergestalt.bcl.client.ProxyConnectionOpener
import io.bimmergestalt.bcl.protocols.DemuxedProtocolFactory
import io.bimmergestalt.bcl.protocols.Protocol
import io.bimmergestalt.bcl.protocols.ProxyClientConnection
import io.bimmergestalt.bcl.protocols.WatchdogProtocol
import io.bimmergestalt.bcl.server.BclServerTransport
import org.tinylog.Logger
import java.io.IOException
import java.io.OutputStream

class BclDemuxer(val bclTransport: BclServerTransport,
                 val protocolFactories: Map<Short, DemuxedProtocolFactory>) {

    var running = true

    var demuxedProtocols: MutableMap<Short, Protocol> = HashMap()
    val openConnections: MutableMap<Pair<Short, Short>, ProxyClientConnection> = HashMap()

    fun openProtocols() {
        protocolFactories.forEach { (port, factory) ->
            try {
                demuxedProtocols[port] = factory.onConnect(bclTransport, BclDemuxedConnectionOpener())
            } catch (e: Exception) {
                bclTransport.shutdown()
                throw IOException("Failed to initialize protocol $factory")
            }
        }
    }

    fun run() {
        while (running) {
            val packet = bclTransport.readPacket()
            if (packet != null) {
                handlePacket(packet)
            }
        }
    }

    private fun handlePacket(packet: BclPacket) {
        if (packet.command == BclPacket.COMMAND.OPEN) {
            val protocol = demuxedProtocols[packet.dest]
            if (protocol == null) {
                bclTransport.writePacket(BclPacket.Specialized.Close(packet.src, packet.dest))
            }
            if (protocol is ProxyConnectionOpener) {
                protocol.openConnection(packet.src, packet.dest, bclTransport.str)
            }
        }
        if (packet.command == BclPacket.COMMAND.DATA) {

        }
        else if (packet.command == BclPacket.COMMAND.CLOSE) {

        }
    }

    inner class BclDemuxedConnectionOpener: ProxyConnectionOpener {
        override fun openConnection(
            srcPort: Short,
            destPort: Short,
            client: OutputStream
        ): ProxyClientConnection {
            val connection = synchronized(openConnections) {
                val key = Pair(srcPort, destPort)
                Logger.info {"Opening BCL Connection $srcPort:$destPort"}
                if (openConnections.containsKey(key)) {
                    throw IllegalArgumentException("Duplicate to/from connection")
                }
                val connection = ProxyClientConnection(
                    srcPort,
                    destPort,
                    client,
                    BclOutputStream(srcPort, destPort, bclTransport)
                ) {
                    closeConnection(it)
                }

                openConnections[key] = connection
                bclTransport.openConnectionCount = openConnections.size
                connection
            }
            // bclTransport.writePacket(BclPacket.COMMAND.ACK)
            return connection
        }

        fun closeConnection(connection: ProxyClientConnection) {
            Logger.info {"Closing BCL Connection ${connection.srcPort}:${connection.destPort}"}
            synchronized(openConnections) {
                openConnections.remove(connection.key)
                bclTransport.openConnectionCount = openConnections.size
            }
        }
    }

    fun shutdown() {
        if (running) {
            running = false
            try {
                demuxedProtocols.values.forEach { protocol ->
                    protocol.shutdown()
                }
                openConnections.values.toMutableList().forEach {
                    it.close()
                }
                bclTransport.shutdown()
            } catch (e: Exception) {
                Logger.warn(e) { "Error while shutting down BclMultiplexer" }
            }
        }
    }
}