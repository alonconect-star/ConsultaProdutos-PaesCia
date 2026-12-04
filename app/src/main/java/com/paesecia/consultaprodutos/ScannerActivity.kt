package com.paesecia.consultaprodutos

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class ScannerActivity: AppCompatActivity() {
    private val executor=Executors.newSingleThreadExecutor()
    private val handled=AtomicBoolean(false)
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        val layout=FrameLayout(this)
        val preview=PreviewView(this)
        layout.addView(preview,FrameLayout.LayoutParams(-1,-1))
        val hint=TextView(this).apply { text="Aponte a câmera para o código de barras\nToque em voltar para cancelar"; textSize=17f; setTextColor(-1); setPadding(24,30,24,30); setBackgroundColor(0x99000000.toInt()) }
        val lp=FrameLayout.LayoutParams(-1,-2,android.view.Gravity.TOP)
        layout.addView(hint,lp)
        setContentView(layout)
        val providerFuture=ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            val provider=providerFuture.get()
            val previewUseCase=Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }
            val analysis=ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            val scanner=BarcodeScanning.getClient()
            analysis.setAnalyzer(executor) { proxy ->
                val media=proxy.image
                if(media==null || handled.get()) { proxy.close(); return@setAnalyzer }
                val image=InputImage.fromMediaImage(media,proxy.imageInfo.rotationDegrees)
                scanner.process(image).addOnSuccessListener { codes ->
                    val value=codes.firstOrNull { !it.rawValue.isNullOrBlank() }?.rawValue
                    if(value!=null && handled.compareAndSet(false,true)) {
                        setResult(Activity.RESULT_OK,Intent().putExtra("barcode",value)); finish()
                    }
                }.addOnCompleteListener { proxy.close() }
            }
            try {
                provider.unbindAll()
                provider.bindToLifecycle(this,CameraSelector.DEFAULT_BACK_CAMERA,previewUseCase,analysis)
            } catch(e:Exception) { finish() }
        },ContextCompat.getMainExecutor(this))
    }
    override fun onDestroy() { super.onDestroy(); executor.shutdown() }
}
