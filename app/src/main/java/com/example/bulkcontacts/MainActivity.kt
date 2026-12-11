package com.example.bulkcontacts

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var etStartNumber: TextInputEditText
    private lateinit var etCount: TextInputEditText
    private lateinit var etContactName: TextInputEditText
    private lateinit var btnCreate: Button
    private lateinit var progressBar: ProgressBar
    private lateinit var tvProgress: TextView

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val writeContactsGranted = permissions[Manifest.permission.WRITE_CONTACTS] == true
        if (writeContactsGranted) {
            validateAndStartService()
        } else {
            Toast.makeText(this, "دسترسی نوشتن مخاطبین برای این کار الزامی است!", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        initViews()
        observeServiceProgress()

        btnCreate.setOnClickListener {
            checkPermissionsAndStart()
        }
    }

    private fun initViews() {
        etStartNumber = findViewById(R.id.etStartNumber)
        etCount = findViewById(R.id.etCount)
        etContactName = findViewById(R.id.etContactName)
        btnCreate = findViewById(R.id.btnCreate)
        progressBar = findViewById(R.id.progressBar)
        tvProgress = findViewById(R.id.tvProgress)
    }

    private fun observeServiceProgress() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                ContactGeneratorService.progressState.collect { state ->
                    progressBar.max = if (state.total > 0) state.total else 100
                    progressBar.progress = state.current
                    tvProgress.text = "${state.current} / ${state.total}"

                    btnCreate.isEnabled = !state.isRunning
                    etStartNumber.isEnabled = !state.isRunning
                    etCount.isEnabled = !state.isRunning
                    etContactName.isEnabled = !state.isRunning

                    if (state.isRunning) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }

                    state.statusMessage?.let { msg ->
                        Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                        ContactGeneratorService.clearStatusMessage()
                    }
                }
            }
        }
    }

    private fun checkPermissionsAndStart() {
        val permissionsToRequest = mutableListOf<String>()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_CONTACTS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            permissionsToRequest.add(Manifest.permission.WRITE_CONTACTS)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            permissionsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        if (permissionsToRequest.isNotEmpty()) {
            permissionLauncher.launch(permissionsToRequest.toTypedArray())
        } else {
            validateAndStartService()
        }
    }

    private fun validateAndStartService() {
        val startNumber = etStartNumber.text?.toString()?.trim().orEmpty()
        val countStr = etCount.text?.toString()?.trim().orEmpty()
        val contactName = etContactName.text?.toString()?.trim().orEmpty()

        val rawDigits = if (startNumber.startsWith("+")) startNumber.substring(1) else startNumber
        if (rawDigits.isEmpty() || !rawDigits.all { it.isDigit() }) {
            etStartNumber.error = "شماره شروع معتبر وارد کنید"
            return
        }

        val count = countStr.toIntOrNull()
        if (count == null || count <= 0) {
            etCount.error = "تعداد باید عددی بزرگ‌تر از صفر باشد"
            return
        }

        if (contactName.isEmpty()) {
            etContactName.error = "نام مخاطب را وارد کنید"
            return
        }

        val serviceIntent = Intent(this, ContactGeneratorService::class.java).apply {
            putExtra(ContactGeneratorService.EXTRA_START_NUMBER, startNumber)
            putExtra(ContactGeneratorService.EXTRA_COUNT, count)
            putExtra(ContactGeneratorService.EXTRA_CONTACT_NAME, contactName)
        }

        ContextCompat.startForegroundService(this, serviceIntent)
    }
}
