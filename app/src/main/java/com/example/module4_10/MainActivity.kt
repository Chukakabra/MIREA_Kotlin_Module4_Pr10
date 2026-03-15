package com.example.module4_10

import android.Manifest
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.os.Build
import android.os.Bundle
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.google.android.gms.location.*
import kotlinx.coroutines.*
import java.util.*
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

class MainActivity : ComponentActivity() {

    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var locationRequest: LocationRequest
    private lateinit var locationCallback: LocationCallback

    private val _locationState = mutableStateOf<LocationState>(LocationState.Initial)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val fineGranted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] ?: false
        val coarseGranted = permissions[Manifest.permission.ACCESS_COARSE_LOCATION] ?: false

        when {
            fineGranted || coarseGranted -> {
                _locationState.value = LocationState.Ready
            }
            else -> {
                _locationState.value = LocationState.Error(
                    "Разрешения не предоставлены. Невозможно определить местоположение."
                )
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)

        locationRequest = LocationRequest.Builder(
            Priority.PRIORITY_HIGH_ACCURACY,
            10000
        ).setWaitForAccurateLocation(true)
            .setMinUpdateIntervalMillis(5000)
            .setMaxUpdateDelayMillis(15000)
            .build()

        locationCallback = object : LocationCallback() {
            override fun onLocationResult(locationResult: LocationResult) {
                locationResult.lastLocation?.let { location ->
                    fusedLocationClient.removeLocationUpdates(locationCallback)
                    getAddressFromLocation(location.latitude, location.longitude)
                }
            }
        }

        setContent {
            MaterialTheme {
                LocationScreen(
                    locationState = _locationState.value,
                    onGetAddressClick = { checkPermissionsAndGetLocation() }
                )
            }
        }
    }

    private fun checkPermissionsAndGetLocation() {
        val finePermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        )
        val coarsePermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )

        when {
            finePermission == PackageManager.PERMISSION_GRANTED ||
                    coarsePermission == PackageManager.PERMISSION_GRANTED -> {
                _locationState.value = LocationState.Loading
                getCurrentLocation()
            }
            else -> {
                permissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )
                )
            }
        }
    }

    private fun getCurrentLocation() {
        try {
            fusedLocationClient.lastLocation.addOnSuccessListener { location ->
                if (location != null) {
                    getAddressFromLocation(location.latitude, location.longitude)
                } else {
                    requestNewLocation()
                }
            }.addOnFailureListener { exception ->
                _locationState.value = LocationState.Error(
                    "Ошибка получения локации: ${exception.message}"
                )
            }
        } catch (e: SecurityException) {
            _locationState.value = LocationState.Error(
                "Нет разрешений на определение местоположения"
            )
        }
    }

    private fun requestNewLocation() {
        try {
            fusedLocationClient.requestLocationUpdates(
                locationRequest,
                locationCallback,
                Looper.getMainLooper()
            )

            CoroutineScope(Dispatchers.Main).launch {
                delay(15000)
                fusedLocationClient.removeLocationUpdates(locationCallback)
                if (_locationState.value is LocationState.Loading) {
                    _locationState.value = LocationState.Error(
                        "Таймаут получения локации. Проверьте GPS."
                    )
                }
            }
        } catch (e: SecurityException) {
            _locationState.value = LocationState.Error(
                "Нет разрешений на определение местоположения"
            )
        }
    }

    private fun getAddressFromLocation(latitude: Double, longitude: Double) {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val geocoder = Geocoder(this@MainActivity, Locale.getDefault())

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val addresses = suspendCoroutine<List<Address>> { continuation ->
                        geocoder.getFromLocation(
                            latitude,
                            longitude,
                            1,
                            object : Geocoder.GeocodeListener {
                                override fun onGeocode(addresses: MutableList<Address>) {
                                    continuation.resume(addresses)
                                }

                                override fun onError(errorMessage: String?) {
                                    continuation.resume(emptyList())
                                }
                            }
                        )
                    }

                    if (addresses.isNotEmpty()) {
                        val address = addresses[0]
                        val fullAddress = buildAddressString(address)
                        val locationInfo = LocationInfo(
                            latitude = latitude,
                            longitude = longitude,
                            address = fullAddress
                        )
                        withContext(Dispatchers.Main) {
                            _locationState.value = LocationState.Success(locationInfo)
                        }
                    } else {
                        withContext(Dispatchers.Main) {
                            handleGeocodingError(latitude, longitude)
                        }
                    }
                } else {
                    val addresses = geocoder.getFromLocation(latitude, longitude, 1)
                    if (addresses != null && addresses.isNotEmpty()) {
                        val address = addresses[0]
                        val fullAddress = buildAddressString(address)
                        val locationInfo = LocationInfo(
                            latitude = latitude,
                            longitude = longitude,
                            address = fullAddress
                        )
                        withContext(Dispatchers.Main) {
                            _locationState.value = LocationState.Success(locationInfo)
                        }
                    } else {
                        withContext(Dispatchers.Main) {
                            handleGeocodingError(latitude, longitude)
                        }
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    handleGeocodingError(latitude, longitude)
                }
            }
        }
    }

    private suspend fun handleGeocodingError(latitude: Double, longitude: Double) {
        withContext(Dispatchers.Main) {
            _locationState.value = LocationState.Success(
                LocationInfo(
                    latitude = latitude,
                    longitude = longitude,
                    address = "Адрес не найден (возможно нет интернета)"
                )
            )
        }
    }

    private fun buildAddressString(address: Address): String {
        val parts = mutableListOf<String>()

        address.getAddressLine(0)?.let { parts.add(it) }

        if (parts.isEmpty()) {
            address.thoroughfare?.let { parts.add(it) }
            address.locality?.let { parts.add(it) }
            address.adminArea?.let { parts.add(it) }
            address.countryName?.let { parts.add(it) }
            address.postalCode?.let { parts.add("Почтовый индекс: $it") }
        }

        return if (parts.isNotEmpty()) {
            parts.joinToString(", ")
        } else {
            "${address.latitude}, ${address.longitude}"
        }
    }
}

sealed class LocationState {
    object Initial : LocationState()
    object Ready : LocationState()
    object Loading : LocationState()
    data class Success(val locationInfo: LocationInfo) : LocationState()
    data class Error(val message: String) : LocationState()
}

data class LocationInfo(
    val latitude: Double,
    val longitude: Double,
    val address: String
)

@Composable
fun LocationScreen(
    locationState: LocationState,
    onGetAddressClick: () -> Unit
) {
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "Моё местоположение",
            fontSize = 24.sp,
            modifier = Modifier.padding(bottom = 32.dp)
        )

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                when (locationState) {
                    is LocationState.Initial -> {
                        Text(
                            text = "Нажмите кнопку для получения адреса",
                            fontSize = 16.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    is LocationState.Ready -> {
                        Text(
                            text = "Разрешения получены, готов к работе",
                            fontSize = 16.sp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    is LocationState.Loading -> {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "Определяем местоположение...",
                            fontSize = 16.sp
                        )
                    }
                    is LocationState.Success -> {
                        Text(
                            text = locationState.locationInfo.address,
                            fontSize = 18.sp,
                            modifier = Modifier.padding(bottom = 16.dp)
                        )
                        Divider()
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "Координаты:",
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = String.format(
                                "Широта: %.6f\nДолгота: %.6f",
                                locationState.locationInfo.latitude,
                                locationState.locationInfo.longitude
                            ),
                            fontSize = 14.sp,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                    is LocationState.Error -> {
                        Text(
                            text = "❌ Ошибка",
                            fontSize = 20.sp,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                        Text(
                            text = locationState.message,
                            fontSize = 16.sp,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(32.dp))

        Button(
            onClick = onGetAddressClick,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
        ) {
            Text(
                text = "Получить мой адрес",
                fontSize = 18.sp
            )
        }
    }
}