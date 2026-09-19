package com.example.osm_map.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.view.Surface
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.example.osm_map.R
import com.example.osm_map.websocket.DeliveryActionService
import com.google.android.material.button.MaterialButton
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class PhotoCaptureActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var btnTakePhoto: MaterialButton
    private lateinit var btnCancel: MaterialButton
    private lateinit var txtAddress: TextView
    private lateinit var imageCapture: ImageCapture
    private lateinit var cameraExecutor: ExecutorService

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_photo_capture)

        previewView  = findViewById(R.id.previewView)
        btnTakePhoto = findViewById(R.id.btnTakePhoto)
        btnCancel    = findViewById(R.id.btnCancel)
        txtAddress   = findViewById(R.id.txtAddress)

        // Affiche l'adresse si passée en extra
        val address = intent.getStringExtra("address")
        if (!address.isNullOrBlank()) txtAddress.text = address

        cameraExecutor = Executors.newSingleThreadExecutor()

        btnTakePhoto.setOnClickListener { takePhoto() }
        btnCancel.setOnClickListener { cancel() }

        if (hasCameraPermission()) {
            startCamera()
        } else {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.CAMERA),
                CAMERA_PERMISSION_REQUEST
            )
        }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()

            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }

            imageCapture = ImageCapture.Builder()
                .setTargetRotation(Surface.ROTATION_0)
                .build()

            try {
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    imageCapture
                )
            } catch (e: Exception) {
                Log.e(TAG, "Erreur démarrage caméra: ${e.message}")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun takePhoto() {
        btnTakePhoto.isEnabled = false
        // Le libelle dit ce qui se passe, au present, dans le meme
        // vocabulaire que le bouton ("Take photo" -> "Taking photo...").
        btnTakePhoto.text = "Taking photo..."

        val photoFile = File(cacheDir, "delivery_proof_${System.currentTimeMillis()}.jpg")
        val outputOptions = ImageCapture.OutputFileOptions.Builder(photoFile).build()

        imageCapture.takePicture(
            outputOptions,
            cameraExecutor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    Log.d(TAG, "Photo sauvegardée: ${photoFile.absolutePath}")
                    runOnUiThread {
                        DeliveryActionService.sendPhotoTaken()
                        Toast.makeText(this@PhotoCaptureActivity, "Photo sent", Toast.LENGTH_SHORT).show()
                        finish()
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    Log.e(TAG, "Erreur capture: ${exception.message}")
                    runOnUiThread {
                        btnTakePhoto.isEnabled = true
                        btnTakePhoto.text = "Take photo"
                        Toast.makeText(this@PhotoCaptureActivity, "Couldn't save the photo - try again", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )
    }

    private fun cancel() {
        DeliveryActionService.sendPhotoFailed()
        finish()
    }

    private fun hasCameraPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == CAMERA_PERMISSION_REQUEST &&
            grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            Toast.makeText(this, "Camera permission denied", Toast.LENGTH_SHORT).show()
            cancel()
        }
    }

    override fun onResume() {
        super.onResume()
        // Voir DeliveryActionService.isPhotoCaptureActive : empêche
        // "show me the map"/"recenter" de fermer cet écran (et d'abandonner
        // une photo en cours) tant qu'il est au premier plan.
        DeliveryActionService.isPhotoCaptureActive = true
    }

    override fun onPause() {
        super.onPause()
        DeliveryActionService.isPhotoCaptureActive = false
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
    }

    companion object {
        private const val TAG = "PhotoCaptureActivity"
        private const val CAMERA_PERMISSION_REQUEST = 2001
    }
}