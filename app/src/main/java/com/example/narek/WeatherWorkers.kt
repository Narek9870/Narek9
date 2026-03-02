package com.example.narek

import android.app.Notification
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.random.Random

const val NOTIFICATION_ID = 100

// Синглтон для отслеживания общего прогресса всех параллельных Worker-ов
object WeatherProgressTracker {
    private val statuses = mutableMapOf<String, Boolean>()

    // Поток для передачи текста на главный экран (UI)
    private val _progressText = MutableStateFlow("Ожидание старта")
    val progressText: StateFlow<String> = _progressText.asStateFlow()

    @Synchronized
    fun setStarted(city: String): String {
        statuses[city] = false
        val text = buildText()
        _progressText.value = text // Обновляем UI
        return text
    }

    @Synchronized
    fun setFinished(city: String): String {
        statuses[city] = true
        val text = buildText()
        _progressText.value = text // Обновляем UI
        return text
    }

    @Synchronized
    fun setFinalReport(temp: Int) {
        val text = "Отчёт готов! Средняя температура: ${if(temp > 0) "+" else ""}$temp°C"
        _progressText.value = text
    }

    @Synchronized
    fun clear() {
        statuses.clear()
        _progressText.value = "Подготовка..."
    }

    private fun buildText(): String {
        val done = statuses.filterValues { it == true }.keys.toList()
        val inProgress = statuses.filterValues { it == false }.keys.toList()

        return when {
            done.isEmpty() -> "Загружаем погоду для ${statuses.size} городов…"
            inProgress.isEmpty() -> "Все данные получены, формируем отчёт…"
            else -> "Готово: ${done.joinToString(", ")}.\nВ процессе: ${inProgress.joinToString(", ")}…"
        }
    }
}

class WeatherWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val city = inputData.getString("CITY") ?: "Неизвестно"

        // 1. Отмечаем, что начали, и получаем текст для уведомления
        val startText = WeatherProgressTracker.setStarted(city)
        val notification = createNotification(startText)

        // 2. Делаем сервис приоритетным (Foreground Service)
        val foregroundInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
        setForeground(foregroundInfo)

        // Имитируем запрос в сеть (от 3 до 8 секунд, чтобы города заканчивали в разное время)
        delay(Random.nextLong(3000, 8000))
        val temp = Random.nextInt(-10, 30)

        // 3. Отмечаем, что закончили, и обновляем общее уведомление
        val finishText = WeatherProgressTracker.setFinished(city)
        updateNotification(finishText)

        return Result.success(workDataOf("TEMP" to temp))
    }

    private fun createNotification(text: String): Notification {
        return NotificationCompat.Builder(applicationContext, "WEATHER_CHANNEL")
            .setSmallIcon(android.R.drawable.ic_menu_info_details) // Системная иконка
            .setContentTitle("Сбор данных")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text)) // Чтобы длинный текст влезал
            .setOngoing(true) // Нельзя смахнуть, пока работает
            .build()
    }

    private fun updateNotification(text: String) {
        try {
            NotificationManagerCompat.from(applicationContext)
                .notify(NOTIFICATION_ID, createNotification(text))
        } catch (e: SecurityException) {
            // Игнорируем, если нет прав на уведомления
        }
    }
}

class ReportWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // Получаем массив температур от всех параллельных Worker-ов
        val temps = inputData.getIntArray("TEMP") ?: intArrayOf()
        val averageTemp = if (temps.isNotEmpty()) temps.average().toInt() else 0

        // Передаем финальный текст на экран
        WeatherProgressTracker.setFinalReport(averageTemp)

        // Формируем финальное уведомление (которое МОЖНО смахнуть)
        val finalNotification = NotificationCompat.Builder(applicationContext, "WEATHER_CHANNEL")
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentTitle("Отчёт готов!")
            .setContentText("Средняя температура: ${if(averageTemp > 0) "+" else ""}$averageTemp°C")
            .setOngoing(false) // Теперь можно смахнуть
            .build()

        try {
            NotificationManagerCompat.from(applicationContext).notify(NOTIFICATION_ID, finalNotification)
        } catch (e: SecurityException) {}

        return Result.success(workDataOf("AVG_TEMP" to averageTemp))
    }
}