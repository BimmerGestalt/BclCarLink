package io.bimmergestalt.bcl.android

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import io.bimmergestalt.bcl.ConnectionState
import io.bimmergestalt.bcl.MutableConnectionState
import io.bimmergestalt.bcl.multiplex.BclDemuxer
import io.bimmergestalt.bcl.protocols.DemuxedProtocolFactory
import io.bimmergestalt.bcl.server.BclServerTransport
import org.tinylog.kotlin.Logger
import java.io.IOException

class BtServerConnection(val adapter: BluetoothAdapter, val connectionState: MutableConnectionState,
                         val protocolFactories: Iterable<DemuxedProtocolFactory>): Thread() {

	private var socket: BluetoothServerSocket? = null

	var bclConnection: BclServerTransport? = null
		private set
	var bclDemuxer: BclDemuxer? = null
		private set

	override fun run() {
		connectionState.transportState = ConnectionState.TransportState.OPENING
		val serverSocket = try {
			adapter.listenUsingRfcommWithServiceRecord("BCL", BtConnection.SDP_BCL)
		} catch (_: SecurityException) {
			return
		}
		this.socket = serverSocket

		try {
			val socket = connectSocket(serverSocket)
			connectBcl(socket)
		} catch (_: SecurityException) {
			return
		} catch (_: InterruptedException) {
			return
		}
	}

	private fun connectSocket(serverSocket: BluetoothServerSocket): BluetoothSocket {
		connectionState.transportState = ConnectionState.TransportState.OPENING
		try {
			return serverSocket.accept()
		} catch (e: SecurityException) {
			throw e
		} catch (e: IOException) {
			connectionState.transportState = ConnectionState.TransportState.FAILED
			Logger.warn(e) { "IOException opening BluetoothSocket" }
			throw e
		}
	}

	private fun connectBcl(socket: BluetoothSocket) {
		while (socket.isConnected) {
			try {
				connectionState.transportState = ConnectionState.TransportState.ACTIVE
				val bclConnection = BclServerTransport(socket.inputStream, socket.outputStream, connectionState)
				this.bclConnection = bclConnection
				bclConnection.connect()
				val bclDemuxer = BclDemuxer(bclConnection, protocolFactories)
				this.bclDemuxer = bclDemuxer
				bclDemuxer.run()
			} catch (_: SecurityException) {
			} catch (e: IOException) {
				Logger.warn(e) { "IOException communicating BCL" }
			} catch (_: InterruptedException) {
			} finally {
				bclDemuxer?.shutdown()
				bclDemuxer = null
				bclConnection?.shutdown()
				bclConnection = null
			}
			connectionState.transportState = ConnectionState.TransportState.WAITING
			sleep(1000)
		}
	}

	fun shutdown() {
		bclConnection?.shutdown()
		socket?.close()
		interrupt()
	}
}