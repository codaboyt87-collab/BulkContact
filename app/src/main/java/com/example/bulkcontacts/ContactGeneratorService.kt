package com.example.bulkcontacts

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ContentProviderOperation
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.provider.ContactsContract
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.math.BigInteger

data class ContactProgressState(
    val isRunning: Boolean = false,
    val current: Int = 0,
    val total: Int = 0,
    val statusMessage: String? = null
)

class ContactGeneratorService : Service() {

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var generationJob: Job? = null

    companion object {
        const val EXTRA_START_NUMBER = "extra_start_number"
        const val EXTRA_COUNT = "extra_count"
        const val EXTRA_CONTACT_NAME = "extra_contact_name"

        private const val CHANNEL_ID = "contact_generator_channel"
        private const val NOTIFICATION_ID = 1001
        private const val BATCH_SIZE = 100
        private const val BATCH_DELAY_MS = 10L

        private val _progressState = MutableStateFlow(ContactProgressState())
        val progressState: StateFlow<ContactProgressState> = _progressState.asStateFlow()

        fun clearStatusMessage() {
            _progressState.value = _progressState.value.copy(statusMessage = null)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (generationJob?.isActive == true) {
            return START_NOT_STICKY
        }

        val startNumber = intent?.getStringExtra(EXTRA_START_NUMBER) ?: return START_NOT_STICKY
        val count = intent.getIntExtra(EXTRA_COUNT, 0)
        val contactName = intent.getStringExtra(EXTRA_CONTACT_NAME) ?: "Contact"

        if (count <= 0) {
            stopSelf()
            return START_NOT_STICKY
        }

        createNotificationChannel()
        val notification = buildNotification(0, count)

        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)

        startGeneratingContacts(startNumber, count, contactName)

        return START_NOT_STICKY
    }

    private fun startGeneratingContacts(startNumberStr: String, totalCount: Int, baseName: String) {
        generationJob = serviceScope.launch {
            _progressState.value = ContactProgressState(
                isRunning = true,
                current = 0,
                total = totalCount
            )

            try {
                val hasPlusPrefix = startNumberStr.startsWith("+")
                val rawDigits = if (hasPlusPrefix) startNumberStr.substring(1) else startNumberStr
                val digitLength = rawDigits.length
                val startBigInt = BigInteger(rawDigits)

                val ops = ArrayList<ContentProviderOperation>(BATCH_SIZE * 3)
                var processedCount = 0

                for (i in 0 until totalCount) {
                    val currentBigInt = startBigInt.add(BigInteger.valueOf(i.toLong()))
                    val formattedDigits = currentBigInt.toString().padStart(digitLength, '0')
                    val phoneNumber = if (hasPlusPrefix) "+$formattedDigits" else formattedDigits
                    val displayName = "$baseName ${i + 1}"

                    val rawContactInsertIndex = ops.size

                    ops.add(
                        ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                            .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null)
                            .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null)
                            .build()
                    )

                    ops.add(
                        ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                            .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, rawContactInsertIndex)
                            .withValue(
                                ContactsContract.Data.MIMETYPE,
                                ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE
                            )
                            .withValue(
                                ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME,
                                displayName
                            )
                            .build()
                    )

                    ops.add(
                        ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                            .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, rawContactInsertIndex)
                            .withValue(
                                ContactsContract.Data.MIMETYPE,
                                ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE
                            )
                            .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, phoneNumber)
                            .withValue(
                                ContactsContract.CommonDataKinds.Phone.TYPE,
                                ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
                            )
                            .build()
                    )

                    processedCount++

                    if (processedCount % BATCH_SIZE == 0 || processedCount == totalCount) {
                        contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
                        ops.clear()

                        _progressState.value = ContactProgressState(
                            isRunning = true,
                            current = processedCount,
                            total = totalCount
                        )

                        if (processedCount % 500 == 0 || processedCount == totalCount) {
                            updateNotification(processedCount, totalCount)
                        }

                        if (processedCount < totalCount) {
                            delay(BATCH_DELAY_MS)
                        }
                    }
                }

                _progressState.value = ContactProgressState(
                    isRunning = false,
                    current = totalCount,
                    total = totalCount,
                    statusMessage = "عملیات با موفقیت انجام شد ($totalCount مخاطب ساخته شد)."
                )
            } catch (e: Exception) {
                _progressState.value = _progressState.value.copy(
                    isRunning = false,
                    statusMessage = "خطا در ذخیره‌سازی: ${e.localizedMessage}"
                )
            } finally {
                ServiceCompat.stopForeground(this@ContactGeneratorService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "ساخت مخاطبین",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "نمایش وضعیت ساخت مخاطبین در پس‌زمینه"
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(current: Int, total: Int): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("در حال ساخت مخاطبین...")
            .setContentText("$current / $total")
            .setSmallIcon(android.R.drawable.ic_menu_save)
            .setProgress(total, current, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun updateNotification(current: Int, total: Int) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(current, total))
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }
}
