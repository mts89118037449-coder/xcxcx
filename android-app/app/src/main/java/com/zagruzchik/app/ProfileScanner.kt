@file:Suppress("DEPRECATION")
package com.zagruzchik.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Camera
import android.os.Bundle
import android.view.*
import android.widget.*
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.concurrent.Executors

/** Decode luminance locally. No frame leaves the process. */
class ProfileScanner : Activity(), SurfaceHolder.Callback {
    private val worker = Executors.newSingleThreadExecutor()
    private var camera: Camera? = null
    private lateinit var preview: SurfaceView
    private var resumed = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        preview = SurfaceView(this)
        preview.holder.addCallback(this)
        setContentView(FrameLayout(this).apply {
            addView(preview)
            addView(TextView(context).apply {
                setTextColor(-1)
                textSize = 17f
                gravity = Gravity.CENTER
                setBackgroundColor(0xCC100D18.toInt())
                text = "Наведите камеру на QR SoundAura\nОтмена"
                setPadding(24,40,24,40)
                setOnClickListener { finish() }
            }, FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
        })
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.CAMERA),1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode,permissions,results)
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) startCamera() else unavailable()
    }

    private fun unavailable() {
        Toast.makeText(this,"Камера недоступна. Вставьте код из буфера.",Toast.LENGTH_LONG).show()
        finish()
    }

    private fun startCamera() {
        if (!resumed || isFinishing || camera != null || !preview.holder.surface.isValid ||
            checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        runCatching {
            val id = (0 until Camera.getNumberOfCameras()).first {
                Camera.CameraInfo().apply { Camera.getCameraInfo(it,this) }.facing == Camera.CameraInfo.CAMERA_FACING_BACK
            }
            val cam = Camera.open(id)
            camera = cam
            val orientation = Camera.CameraInfo().apply { Camera.getCameraInfo(id,this) }.orientation
            cam.setDisplayOrientation((orientation - windowManager.defaultDisplay.rotation * 90 + 360) % 360)
            val params = cam.parameters
            val size = params.supportedPreviewSizes.minBy { kotlin.math.abs(it.width - 1280) + kotlin.math.abs(it.height - 720) }
            params.setPreviewSize(size.width,size.height)
            if (Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE in params.supportedFocusModes)
                params.focusMode = Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE
            cam.parameters = params
            cam.setPreviewDisplay(preview.holder)
            cam.startPreview()
            scan(cam,size.width,size.height)
        }.onFailure { unavailable() }
    }

    private fun scan(cam: Camera,w: Int,h: Int) {
        if (camera !== cam || isFinishing) return
        cam.setOneShotPreviewCallback { bytes, _ ->
            if (camera === cam) worker.execute {
                val code = runCatching {
                    val src = PlanarYUVLuminanceSource(bytes,w,h,0,0,w,h,false)
                    QRCodeReader().decode(BinaryBitmap(HybridBinarizer(src))).text
                }.getOrNull()
                runOnUiThread {
                    if (camera !== cam) return@runOnUiThread
                    if (code != null && ProfileLink.valid(code)) {
                        setResult(RESULT_OK,Intent().putExtra("profile",code))
                        finish()
                    } else preview.postDelayed({ scan(cam,w,h) },150)
                }
            }
        }
    }

    private fun stopCamera() {
        val old = camera
        camera = null
        old?.release()
    }
    override fun surfaceCreated(holder: SurfaceHolder) = startCamera()
    override fun surfaceChanged(holder: SurfaceHolder,format: Int,width: Int,height: Int) = Unit
    override fun surfaceDestroyed(holder: SurfaceHolder) = stopCamera()
    override fun onResume() { super.onResume(); resumed=true; startCamera() }
    override fun onPause() { resumed=false; stopCamera(); super.onPause() }
    override fun onDestroy() { worker.shutdownNow(); super.onDestroy() }
}
