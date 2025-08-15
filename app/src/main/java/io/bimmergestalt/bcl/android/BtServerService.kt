package io.bimmergestalt.bcl.android

import android.Manifest
import android.annotation.SuppressLint
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.content.Intent
import android.os.*
import android.util.ArrayMap
import androidx.core.content.PermissionChecker
import androidx.lifecycle.LiveData
import io.bimmergestalt.bcl.ConnectionState
import io.bimmergestalt.bcl.android.BtConnection.Companion.SDP_BCL
import org.tinylog.kotlin.Logger
import java.io.IOException
import java.util.*


class BtServerService: Service() {

	companion object {
		private val _state = ConnectionStateLiveData()
		val state: LiveData<ConnectionState> = _state
		private const val INTERVAL_SCAN: Int = 2000
		private const val INTERVAL_KEEPALIVE: Int = 10000
		private const val ETCH_PROXY_PORT: Short = 4007
		private const val ETCH_DEST_PORT: Short = 4004
		val ACTION_SHUTDOWN = "io.bimmergestalt.bcl.android.BtServerService.SHUTDOWN"
	}

	// on startup, check for Bluetooth Connect privilege, stop self if not
	// prune any disconnected sockets
	// scan all the Adapters for car devices
	// create connections if not already connected
	// socket connection is blocking for up to 12s timeout
	// each socket needs its own Thread

	private val handlerThread = HandlerThread("BtServerService")
	private val handler = Handler(handlerThread.looper)
	private var serverSocket: BluetoothServerSocket? = null
	private val btThreads = ArrayMap<String, BtConnection>()      // bt address to thread


	override fun onBind(intent: Intent?): IBinder? {
		return null
	}

	override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
		if (!hasBluetoothPermission()) {
			Logger.warn { "Bluetooth permission is missing, not starting" }
			stopSelf(startId)
			return START_NOT_STICKY
		}
		if (intent?.action != ACTION_SHUTDOWN) {
			startServer()
		} else {
			stopSelf()
		}
		return START_STICKY
	}

	private fun hasBluetoothPermission(): Boolean {
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
			if (PermissionChecker.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PermissionChecker.PERMISSION_GRANTED) {
				return true
			}
		} else {
			if (PermissionChecker.checkSelfPermission(this, Manifest.permission.BLUETOOTH) == PermissionChecker.PERMISSION_GRANTED) {
				return true
			}
		}
		return false
	}

	@SuppressLint("MissingPermission")
	private fun startServer() {
		val server = this.getSystemService(BluetoothManager::class.java).adapter.listenUsingRfcommWithServiceRecord("BCL", SDP_BCL)
		serverSocket = server
		handlerThread.start()
		handler.post {
			acceptConnections()
		}
	}

	private fun acceptConnections() {
		while (true) {
			try {
				val connection = serverSocket?.accept()
				// wrap in BtConnection
			} catch (e: IOException) {
				Logger.info("Received error when accepting server connection, shutting down")
				return
			}
		}
	}

	private fun tryConnection(device: BluetoothDevice): BtConnection {
		return BtConnection(device, _state, listOf(
			BclTunnelReport.Factory(this, device.brand ?: "bmw"),
			EtchProxyService.Factory(this, ETCH_PROXY_PORT, ETCH_DEST_PORT,
				device.brand ?: "bmw", _state)
		))
	}

	private fun stopServer() {
		serverSocket?.close()
		handlerThread.looper.quit()
	}

	private fun disconnect() {
		Logger.info {"Shutting down BtServerService"}
		synchronized(btThreads) {
			btThreads.values.forEach {
				it?.shutdown()
			}
			btThreads.clear()
		}
	}

	override fun onDestroy() {
		super.onDestroy()
		stopServer()
		disconnect()
	}
}