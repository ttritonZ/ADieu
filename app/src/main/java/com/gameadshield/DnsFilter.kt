package com.gameadshield

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * Reads DNS queries that Android routes into the VPN tunnel. Queries for ad domains get an
 * instant "blocked" answer; everything else is forwarded to the real DNS server through a
 * socket that bypasses the tunnel, and the answer is written back.
 *
 * The tunnel only carries DNS lookups of the apps the person chose (per-app VPN), and only those to
 * the tunnel's fake DNS address, so those apps run at normal speed - none of their actual data passes
 * through this app.
 */
class DnsFilter(
    private val tun: ParcelFileDescriptor,
    private val blocklist: Blocklist,
    private val upstream: () -> List<InetAddress>,
    private val protect: (DatagramSocket) -> Boolean,
    private val isBlocking: () -> Boolean,
    private val onQuery: (name: String, from: DnsPacket.Udp) -> Unit,
    /** Packages behind a lookup; only asked for names that have an app exception. */
    private val ownersOf: (DnsPacket.Udp) -> Collection<String> = { emptyList() },
) {
    @Volatile
    var isAlive = true
        private set

    private val input = FileInputStream(tun.fileDescriptor)
    private val output = FileOutputStream(tun.fileDescriptor)
    private val pool = Executors.newFixedThreadPool(6)
    private val reader = Thread({ loop() }, "dns-filter")

    fun start() = reader.start()

    /** Asks the loop to finish; it closes the tunnel itself within ~300 ms. */
    fun stop() {
        isAlive = false
    }

    private fun loop() {
        val buf = ByteArray(32768)
        val poll = StructPollfd()
        poll.fd = tun.fileDescriptor
        poll.events = OsConstants.POLLIN.toShort()
        val polls = arrayOf(poll)
        try {
            while (isAlive) {
                val ready = try {
                    Os.poll(polls, 300)
                } catch (e: ErrnoException) {
                    if (e.errno == OsConstants.EINTR) continue
                    break
                }
                if (ready <= 0) continue
                val revents = poll.revents.toInt()
                if ((revents and OsConstants.POLLIN) != 0) {
                    val n = try {
                        input.read(buf)
                    } catch (e: IOException) {
                        break
                    }
                    if (n > 0) handle(buf, n)
                } else if ((revents and (OsConstants.POLLERR or OsConstants.POLLHUP or OsConstants.POLLNVAL)) != 0) {
                    break
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "filter loop crashed", t)
        } finally {
            isAlive = false
            pool.shutdownNow()
            try {
                tun.close()
            } catch (_: IOException) {
            }
        }
    }

    private fun handle(packet: ByteArray, len: Int) {
        val udp = DnsPacket.parseUdp(packet, len) ?: return
        if (udp.dstPort != 53) return
        val query = udp.payload
        val q = DnsPacket.parseQuestion(query)
        if (q != null) {
            // Names the built-in list already handles are not interesting to the person; everything else is logged.
            if (!blocklist.isBuiltInBlocked(q.name)) onQuery(q.name, udp)
            if (isBlocking() && blocklist.isBlocked(q.name) &&
                !(blocklist.hasExemption(q.name) && blocklist.isExemptFor(q.name, ownersOf(udp)))
            ) {
                reply(udp, DnsPacket.blockedReply(query, q))
                return
            }
        }
        try {
            pool.execute { forward(udp, query) }
        } catch (_: RejectedExecutionException) {
        }
    }

    private fun forward(udp: DnsPacket.Udp, query: ByteArray) {
        for (server in upstream()) {
            val answer = askUpstream(server, query)
            if (answer != null) {
                reply(udp, answer)
                return
            }
        }
    }

    private fun askUpstream(server: InetAddress, query: ByteArray): ByteArray? {
        val socket = DatagramSocket()
        try {
            if (!protect(socket)) return null // must not loop back into our own tunnel
            socket.soTimeout = 2500
            socket.connect(InetSocketAddress(server, 53))
            socket.send(DatagramPacket(query, query.size))
            val rb = ByteArray(4096)
            val rp = DatagramPacket(rb, rb.size)
            socket.receive(rp)
            return rb.copyOf(rp.length)
        } catch (e: IOException) {
            return null
        } finally {
            socket.close()
        }
    }

    /** Sends [payload] back to the app that asked, with source/destination swapped. */
    private fun reply(request: DnsPacket.Udp, payload: ByteArray) {
        val packet = DnsPacket.buildUdp(
            srcIp = request.dstIp,
            dstIp = request.srcIp,
            srcPort = request.dstPort,
            dstPort = request.srcPort,
            payload = payload,
        ) ?: return // oversized answers (rare) are dropped; the app simply retries
        try {
            synchronized(output) { output.write(packet) }
        } catch (_: IOException) {
        }
    }

    private companion object {
        const val TAG = "DnsFilter"
    }
}
