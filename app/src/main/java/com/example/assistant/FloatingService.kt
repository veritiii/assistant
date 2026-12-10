package com.example.assistant

import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast

class FloatingService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var rabbit: TextView
    private lateinit var params: WindowManager.LayoutParams

    private var initialX = 0
    private var initialY = 0
    private var initialTouchX = 0f
    private var initialTouchY = 0f
    private var moved = false

    private val ui = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForeground(1, buildNotification())
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        rabbit = TextView(this).apply {
            text = "🐰"
            textSize = 40f
            gravity = Gravity.CENTER
            setPadding(12, 12, 12, 12)
        }

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 100
            y = 300
        }

        rabbit.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (Math.abs(dx) > 10 || Math.abs(dy) > 10) moved = true
                    params.x = initialX + dx
                    params.y = initialY + dy
                    windowManager.updateViewLayout(rabbit, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) askTask()
                    true
                }
                else -> false
            }
        }

        windowManager.addView(rabbit, params)
    }

    private fun askTask() {
        val input = EditText(this).apply { hint = "Что сделать?" }
        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Задача для ассистента")
            .setView(input)
            .setPositiveButton("Выполнить") { _, _ ->
                val task = input.text.toString().trim()
                if (task.isNotEmpty()) runTask(task)
            }
            .setNegativeButton("Убрать кролика") { _, _ -> stopSelf() }
            .create()

        dialog.window?.setType(
            if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else WindowManager.LayoutParams.TYPE_PHONE
        )
        dialog.show()
    }

    private fun runTask(task: String) {
        if (AssistantService.instance == null) {
            toast("Включите сервис доступа «Ассистент» в специальных возможностях")
            return
        }
        Thread {
            var last = "Готово"
            AgentLoop(task, { msg -> last = msg }, { false }).run()
            ui.post { Toast.makeText(this@FloatingService, last, Toast.LENGTH_LONG).show() }
        }.start()
    }

    private fun toast(msg: String) {
        ui.post { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel("rabbit", "Кролик", NotificationManager.IMPORTANCE_LOW)
            )
            return Notification.Builder(this, "rabbit")
                .setContentTitle("Кролик-ассистент")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .build()
        }
        @Suppress("DEPRECATION")
        return Notification.Builder(this)
            .setContentTitle("Кролик-ассистент")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build()
    }

    override fun onDestroy() {
        if (::rabbit.isInitialized) windowManager.removeView(rabbit)
        super.onDestroy()
    }
}
