package com.example.assistant

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    @Volatile private var stopRequested = false
        private lateinit var logView: TextView

            override fun onCreate(savedInstanceState: Bundle?) {
                    super.onCreate(savedInstanceState)
                            setContentView(R.layout.activity_main)

                                    logView = findViewById(R.id.log)
                                            val input = findViewById<EditText>(R.id.input)

                                                    findViewById<Button>(R.id.send).setOnClickListener {
                                                                val task = input.text.toString().trim()
                                                                            if (task.isEmpty()) return@setOnClickListener
                                                                                        if (startTask(task)) input.setText("")
                                                                                                }
                                                                                                        findViewById<Button>(R.id.stop).setOnClickListener {
                                                                                                                    stopRequested = true
                                                                                                                                log("Стоп запрошен.")
                                                                                                                                        }
                                                                                                                                            }

                                                                                                                                                private fun startTask(task: String): Boolean {
                                                                                                                                                        if (AssistantService.instance == null) {
                                                                                                                                                                    log("Сервис доступа выключен. Включите «Ассистент» в настройках специальных возможностей.")
                                                                                                                                                                                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                                                                                                                                                                            return false
                                                                                                                                                                                                    }
                                                                                                                                                                                                            stopRequested = false
                                                                                                                                                                                                                    log("Вы: $task")
                                                                                                                                                                                                                            Thread {
                                                                                                                                                                                                                                        AgentLoop(task, { msg -> log(msg) }, { stopRequested }).run()
                                                                                                                                                                                                                                                }.start()
                                                                                                                                                                                                                                                        // Сворачиваем чат, чтобы ассистент работал с экранами других приложений.
                                                                                                                                                                                                                                                                moveTaskToBack(true)
                                                                                                                                                                                                                                                                        return true
                                                                                                                                                                                                                                                                            }

                                                                                                                                                                                                                                                                                private fun log(msg: String) {
                                                                                                                                                                                                                                                                                        runOnUiThread { logView.append("\n$msg") }
                                                                                                                                                                                                                                                                                            }
                                                                                                                                                                                                                                                                                            }
                                                                                                                                                                                                                                                                                            