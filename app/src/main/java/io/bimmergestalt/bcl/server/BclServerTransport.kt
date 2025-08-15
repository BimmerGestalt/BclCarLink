package io.bimmergestalt.bcl.server

import com.google.common.io.CountingInputStream
import com.google.common.io.CountingOutputStream
import io.bimmergestalt.bcl.*
import io.bimmergestalt.bcl.ByteArrayExt.decodeHex
import io.bimmergestalt.bcl.protocols.*
import org.tinylog.Logger
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Runs the BCL protocol over the given socket streams
 */
class BclServerTransport(input: InputStream, output: OutputStream, val connectionState: MutableConnectionState): BclPacketSender {
	companion object {
		private const val SESSION_INIT_WAIT = 1000L
	}

	@Suppress("UnstableApiUsage")
	private val input = CountingInputStream(input)
	private val output = CountingOutputStream(output)
	private val packetOutput = BclPacketSenderConcrete(output)

	@Suppress("UnstableApiUsage")
	val bytesRead: Long
		get() = input.count
	val bytesWritten: Long
		get() = output.count
	var openConnectionCount: Int = 0

	var state: ConnectionState.BclState
		private set(value) { connectionState.bclState = value }
		get() = connectionState.bclState
	val isConnected: Boolean
		get() = connectionProtocol != null
	private var connectionProtocol: BclPacket.Specialized.SelectProto? = null
	var startupTimestamp = 0L
	val instanceId = 10
	val bufferSize = 16*1024

	@Throws(IOException::class)
	fun connect() {
		state = ConnectionState.BclState.OPENING
		waitForInit()
		sendHandshake()
		waitForProtocol()
	}

	private fun waitForInit() {
		val inputData = ByteArray(4)
		val expected = "12345678".decodeHex()
		while (true) {
			// read 4 bytes, however long it takes
			input.mark(4)
			input.read(inputData)
			if (inputData.contentEquals(expected)) {
				state = ConnectionState.BclState.NEGOTIATING
				return
			} else {
				input.reset()
				input.read()    // discard one byte, try again with a new window
			}
		}
	}

	private fun sendHandshake() {
		packetOutput.writePacket(
			BclPacket.Specialized.Handshake(3, instanceId.toShort(), bufferSize)
		)
	}
	private fun waitForProtocol() {
		val inputData = ByteArray(14)  // selectproto + knock
		while (connectionProtocol == null) {
			input.mark(inputData.size)
			input.read(inputData)
			input.reset()

			// throws if incorrect handshake packet
			readProtocol()
			readKnock()
		}
		startupTimestamp = System.currentTimeMillis()
	}

	private fun readProtocol() {
		val packet = BclPacket.readFrom(input)
		if (packet !is BclPacket.Specialized.SelectProto) {
			state = ConnectionState.BclState.FAILED
			throw IOException("Did not receive BCL selectproto")
		}
		connectionProtocol = packet
	}

	private fun readKnock() {
		val packet = BclPacket.readFrom(input)
		if (packet !is BclPacket.Specialized.Knock) {
			state = ConnectionState.BclState.FAILED
			throw IOException("Did not receive BCL knock")
		}
		state = ConnectionState.BclState.ACTIVE
	}

	fun readPacket(): BclPacket? {
		val packet = BclPacket.readFrom(input)
		packetOutput.writePacket(BclPacket.Specialized.DataAck(8 + packet.data.size))

		if (packet.dest == 5001.toShort() || (packet.command != BclPacket.COMMAND.DATA && packet.command != BclPacket.COMMAND.DATAACK)) {
			Logger.info {"Received support packet $packet"}
		}
		when (packet.command) {
			BclPacket.COMMAND.OPEN -> return packet
			BclPacket.COMMAND.DATA -> return packet
			BclPacket.COMMAND.CLOSE -> return packet
			BclPacket.COMMAND.HANGUP -> shutdown()
			else -> Logger.warn {"Received unhandled packet $packet"}
		}
		return null
	}

	override fun writePacket(packet: BclPacket) {
		packetOutput.writePacket(packet)
	}

	fun getReport() = BclConnectionReport(
		startupTimestamp,
		bytesRead, bytesWritten,
		openConnectionCount,
		instanceId.toShort(),
		0,
		bufferSize,
		0,
		state.asBclReport()
	)

	fun shutdown() {
		try {
			packetOutput.writePacket(BclPacket(BclPacket.COMMAND.HANGUP, 0, 0, ByteArray(0)))
			output.flush()
		} catch (e: Exception) {
			Logger.warn(e) {"Error while shutting down BCL"}
		} finally {
			state = ConnectionState.BclState.SHUTDOWN
		}
	}
}