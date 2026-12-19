package com.zagruzchik.app

import org.junit.Assert.*
import org.junit.Test

class PacketRateTest {
    @Test fun rateExcludesUndatedLastPacketAndHandlesVbr() {
        val meter = PacketRate()
        repeat(150) { assertNull(meter.accept(it * 20000L, if (it%2==0) 300 else 500)) }
        assertEquals(160, meter.accept(3000000,10000))
    }
    @Test fun seekAndTrackChangesNeverJoinWindows() {
        val meter = PacketRate()
        repeat(140) { meter.accept(it*20000L,600) }
        repeat(140) { assertNull(meter.accept(it*20000L,900)) }
        meter.reset()
        repeat(140) { assertNull(meter.accept(3000000L + it*20000L,500)) }
        repeat(140) { assertNull(meter.accept(10000000L + it*20000L,800)) }
        assertNull(meter.accept(13000000,0))
    }
    @Test fun qrRoundTripAndRejectedPreviewCanRetry() {
        val addr = java.net.NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<java.net.Inet4Address>().first { it.isSiteLocalAddress }
        val text = """{"format":"soundaura-profile","version":1,"favorites":[{"title":"Снег","artist":"Май"}],"playlists":[],"albums":[],"settings":{"theme":"dark"}}"""
        val ack = java.util.concurrent.CountDownLatch(1)
        ProfileLink.serve(addr,text) { ack.countDown() }.use { session ->
            val matrix = QrSync.encodeQrMatrix(session.code)
            val pixels = IntArray(370*370) { i ->
                if (matrix.getOrNull(i/3700-4)?.getOrNull(i%370/10-4)==true) 0xff000000.toInt() else -1
            }
            val source = com.google.zxing.RGBLuminanceSource(370,370,pixels)
            val code = com.google.zxing.qrcode.QRCodeReader().decode(com.google.zxing.BinaryBitmap(
                com.google.zxing.common.HybridBinarizer(source))).text
            assertTrue(runCatching { ProfileLink.receive(code,java.net.Socket(), validate = { error("invalid") }) }.isFailure)
            assertEquals(1L,ack.count)
            val result = ProfileLink.receive(code,java.net.Socket(), validate = {
                val preview = ProfileBackup.preview(it)
                assertTrue(preview.contains("Лайки · 1"))
                assertTrue(preview.contains("Настройки · 1"))
            })
            assertEquals(text, String(result))
            assertTrue(ack.await(3,java.util.concurrent.TimeUnit.SECONDS))
        }
    }
}
