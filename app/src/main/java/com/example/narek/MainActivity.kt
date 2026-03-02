package com.example.narek

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.work.*
import com.example.narek.ui.theme.NarekTheme
import kotlinx.coroutines.flow.Flow

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            NarekTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    WeatherScreen()
                }
            }
        }
    }
}

@Composable
fun WeatherScreen(viewModel: WeatherViewModel = viewModel()) {
    val context = LocalContext.current
    var hasNotificationPermission by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            } else true
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasNotificationPermission = isGranted
    }

    val workInfos by viewModel.workInfosFlow.collectAsState(initial = emptyList())

    // СЛУШАЕМ ЖИВОЙ ТЕКСТ ИЗ ТРЕКЕРА
    val detailedStatusText by WeatherProgressTracker.progressText.collectAsState()

    // Проверяем, идет ли сейчас работа
    val isRunning = workInfos.any { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED }
    val isFinished = workInfos.isNotEmpty() && workInfos.all { it.state == WorkInfo.State.SUCCEEDED }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (!hasNotificationPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Text("Приложению нужны права на уведомления", textAlign = TextAlign.Center)
            Spacer(modifier = Modifier.height(8.dp))
            Button(onClick = { permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
                Text("Разрешить уведомления")
            }
            Spacer(modifier = Modifier.height(24.dp))
        }

        // ВЫВОДИМ ЖИВОЙ ТЕКСТ НА ЭКРАН
        Text(
            text = if (isRunning || isFinished) detailedStatusText else "Ожидание старта",
            fontSize = 20.sp,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.primary
        )

        Spacer(modifier = Modifier.height(32.dp))

        Button(
            onClick = { viewModel.startWeatherFetch() },
            enabled = !isRunning && hasNotificationPermission
        ) {
            Text("Собрать прогноз")
        }
    }
}

class WeatherViewModel(application: Application) : AndroidViewModel(application) {
    private val workManager = WorkManager.getInstance(application)
    private val workName = "WeatherFetchJob"

    val workInfosFlow: Flow<List<WorkInfo>> = workManager.getWorkInfosForUniqueWorkFlow(workName)

    fun startWeatherFetch() {
        val cities = listOf("Москва", "Лондон", "Нью-Йорк")

        // 1. Очищаем старые статусы перед новым запуском!
        WeatherProgressTracker.clear()

        // 2. Создаем список задач для ПАРАЛЛЕЛЬНОГО выполнения
        val weatherRequests = cities.map { city ->
            OneTimeWorkRequestBuilder<WeatherWorker>()
                .setInputData(workDataOf("CITY" to city))
                .build()
        }

        // 3. Финальная задача, которая собирает данные
        // ArrayCreatingInputMerger собирает результаты 3 задач в один массив!
        val reportRequest = OneTimeWorkRequestBuilder<ReportWorker>()
            .setInputMerger(ArrayCreatingInputMerger::class)
            .build()

        // 4. Запускаем цепочку
        workManager.beginUniqueWork(
            workName,
            ExistingWorkPolicy.REPLACE,
            weatherRequests // ЭТИ 3 ЗАДАЧИ ЗАПУСТЯТСЯ ОДНОВРЕМЕННО
        )
            .then(reportRequest) // ЭТА ЗАДАЧА ЗАПУСТИТСЯ ПОСЛЕ НИХ
            .enqueue()
    }
}