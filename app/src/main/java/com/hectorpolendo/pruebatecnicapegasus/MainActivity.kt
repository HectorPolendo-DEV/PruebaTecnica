package com.hectorpolendo.pruebatecnicapegasus

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.hectorpolendo.pruebatecnicapegasus.databinding.ActivityMainBinding
import com.mapbox.api.directions.v5.DirectionsCriteria
import com.mapbox.api.optimization.v1.MapboxOptimization
import com.mapbox.api.optimization.v1.models.OptimizationResponse
import com.mapbox.geojson.LineString
import com.mapbox.geojson.Point
import com.mapbox.maps.CameraOptions
import com.mapbox.maps.MapView
import com.mapbox.maps.plugin.annotation.generated.PointAnnotationOptions
import com.mapbox.maps.plugin.annotation.generated.PolylineAnnotationOptions
import com.mapbox.maps.plugin.gestures.addOnMapClickListener
import com.mapbox.maps.plugin.locationcomponent.location
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.appcompat.app.AlertDialog
import com.mapbox.maps.plugin.LocationPuck2D
import com.mapbox.maps.plugin.annotation.annotations
import com.mapbox.maps.plugin.annotation.generated.createPointAnnotationManager
import com.mapbox.maps.plugin.annotation.generated.createPolylineAnnotationManager
import retrofit2.Call
import retrofit2.Callback
import retrofit2.Response
import androidx.core.graphics.createBitmap
import com.mapbox.api.optimization.v1.models.OptimizationWaypoint
import com.mapbox.maps.plugin.annotation.generated.PointAnnotationManager
import com.mapbox.maps.plugin.annotation.generated.PolylineAnnotationManager

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var mapView: MapView
    private val selectedLocations = mutableListOf<Point>()
    private val maxLocations = 6
    private var canAddPoints = false
    private var routeShown = false
    private var cameraCentered = false
    private var currentLocation: Point? = null

    private lateinit var pointAnnotationManager: PointAnnotationManager
    private lateinit var polylineAnnotationManager: PolylineAnnotationManager

    private val requestLocation = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        if (hasLocationPermission()) enableUserLocation()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        binding = ActivityMainBinding.inflate(layoutInflater)

        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        mapView = binding.mapView

        //INICIACION DE MARCADORES Y RUTAS
        polylineAnnotationManager = mapView.annotations.createPolylineAnnotationManager()
        pointAnnotationManager = mapView.annotations.createPointAnnotationManager()

        //PERMISOS
        if (hasLocationPermission()) {
            enableUserLocation()
        } else {
            requestLocation.launch(
                arrayOf(
                    ACCESS_FINE_LOCATION,
                    ACCESS_COARSE_LOCATION
                )
            )
        }

        showAlertDialog()

        // AGREGAR MARCADORES
        mapView.mapboxMap.addOnMapClickListener { point ->
            if (canAddPoints) {
                if (selectedLocations.size < maxLocations) {
                    selectedLocations.add(point)
                    addTempMarker(point)
                }
            }
            true
        }

        // BOTON DE INICIO DE RUTA
        binding.btnStartRoute.setOnClickListener {
            startRoute()
        }

        //BOTON DE CENTRADO DE CAMARA
        binding.btnMyLocation.setOnClickListener {
            if (currentLocation != null) {
                mapView.mapboxMap.setCamera(
                    CameraOptions.Builder()
                        .center(currentLocation)
                        .zoom(14.0)
                        .build()
                )
            } else {
                Toast.makeText(this, getString(R.string.location_error), Toast.LENGTH_SHORT).show()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun enableUserLocation() {

        // UBICACION DEL USUARIO Y MARCADOR ESPECIAL
        val plugin = mapView.location
        plugin.updateSettings {
            enabled = true
            pulsingEnabled = true
            locationPuck = LocationPuck2D()
        }

        plugin.addOnIndicatorPositionChangedListener { point ->
            currentLocation = point
            if (!cameraCentered) {
                mapView.mapboxMap.setCamera(
                    CameraOptions.Builder()
                        .center(point)
                        .zoom(14.0)
                        .build()
                )
                cameraCentered = true
            }

            // SI NO HAY MARCADORES SE AGREGA A LA LISTA LA UBICACION DEL USUARIO (DE AHI PARTIRÁ EL PEDIDO)
            if (selectedLocations.isEmpty()) {
                selectedLocations.add(0, point)
            }
        }
    }

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            this, ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            this, ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    private fun requestOptimizedRoute() {
        /*
            ESTA INSTANCIA OBTIENE LAS COORDENADAS DE LOS PUNTOS AGREGADOS Y
            SE LE ASIGNA UN PERFIL DE CONDUCCIÓN, SE LE INDICA QUE EL ORIGEN
            SERÁ LA UBICACION DEL USUARIO Y EL DESTINO FINAL SERÁ EL MARCADOR MÁS LEJANO
        */
        val client = MapboxOptimization.builder()
            .accessToken(getString(R.string.mapbox_access_token))
            .coordinates(selectedLocations)
            .profile(DirectionsCriteria.PROFILE_DRIVING)
            .overview(DirectionsCriteria.OVERVIEW_FULL)
            .roundTrip(false)
            .source("first")
            .destination("last")
            .build()


        client.enqueueCall(object : Callback<OptimizationResponse> {
            override fun onResponse(
                call: Call<OptimizationResponse>,
                response: Response<OptimizationResponse>
            ) {
                if (response.isSuccessful) {
                    val body = response.body()
                    val route = body?.trips()?.firstOrNull()
                    if (route?.geometry() != null) {
                        //SE OBTIENE LA RUTA YA ORDENADA DEL RECORRIDO Y SE MANDA A DIBUJAR
                        drawRoute(route.geometry()!!)

                        // BORRA EL ICONO DE BANDERA
                        pointAnnotationManager.deleteAll()

                        val waypoints: List<OptimizationWaypoint>? = body.waypoints()
                            ?.sortedBy { it.waypointIndex() }

                        // PARA CADA MARCADOR SE OBTIENE SUS COORDENADAS, PARA AÑADIRLE UN NUEVO DISEÑO AL MARCADOR
                        waypoints?.forEach { wp ->
                            val idx = wp.waypointIndex()
                            if (idx > 0) {
                                val coord: Point? = wp.location()
                                if (coord != null) {
                                    val point = Point.fromLngLat(coord.longitude(), coord.latitude())
                                    val bitmap = createNumberedMarker(idx)
                                    val options = PointAnnotationOptions()
                                        .withPoint(point)
                                        .withIconImage(bitmap)

                                    // LOS ICONOS ANTERIORES SE REEMPLAZAN POR CIRCULOS CON EL NUMERO DE RUTA
                                    pointAnnotationManager.create(options)
                                }
                            }
                        }
                        // SI LA RUTA SE ESTÁ MOSTRANDO, SE LE ASIGNA OTRO TEXTO AL BOTÓN
                        routeShown = true
                        binding.btnStartRoute.text = getString(R.string.reset)
                    } else {
                        // SI LA RUTA LLEGA NULA SE DA POR HECHO QUE NO SE PUDO CALCULAR
                        Toast.makeText(this@MainActivity, getString(R.string.error), Toast.LENGTH_SHORT).show()
                    }
                } else {
                    Toast.makeText(this@MainActivity, "Error: ${response.code()}", Toast.LENGTH_SHORT).show()
                }
            }

            override fun onFailure(call: Call<OptimizationResponse>, t: Throwable) {
                Toast.makeText(this@MainActivity, "Fallo: ${t.message}", Toast.LENGTH_SHORT).show()
            }
        })
    }

    private fun drawRoute(geometry: String) {
        val lineString = LineString.fromPolyline(geometry, 6)
        val coords = lineString.coordinates()

        // SE LE ASIGNAN LAS PROPIEDADES A LA LINEA DEL RECORRIDO
        val routeLine = PolylineAnnotationOptions()
            .withPoints(coords)
            .withLineColor("#363535")
            .withLineWidth(6.0)
        polylineAnnotationManager.create(routeLine)

        // SE HACE UN ZOOM
        mapView.getMapboxMap().setCamera(
            CameraOptions.Builder()
                .center(coords.first())
                .zoom(10.0)
                .build()
        )
    }

    private fun createNumberedMarker(number: Int): Bitmap {
        // ESTA FUNCION UTILIZA CANVAS PARA LA CREACIÓN DE UN NUEVO ESTILO AL MARCADOR
        val size = 100
        val bmp = createBitmap(size, size)
        val canvas = Canvas(bmp)

        val paintCircle = Paint().apply {
            color = Color.BLACK
            isAntiAlias = true
        }
        canvas.drawCircle(size / 2f, size / 2f, size / 2.5f, paintCircle)

        // SE CREA UN CIRCULO CON TEXTO DENTRO LA CUAL INDICA EL ORDEN DE LA RUTA
        val paintText = Paint().apply {
            color = Color.WHITE
            textSize = 40f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
            isAntiAlias = true
        }
        val xPos = size / 2f
        val yPos = (canvas.height / 2 - (paintText.descent() + paintText.ascent()) / 2)
        canvas.drawText(number.toString(), xPos, yPos, paintText)

        return bmp
    }

    private fun vectorToBitmap(drawableId: Int): Bitmap {
        val drawable = ContextCompat.getDrawable(this, drawableId)!!
        val bmp = createBitmap(100, 100)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bmp
    }

    private fun addTempMarker(point: Point) {
        val bitmap = vectorToBitmap(R.drawable.ic_flag)
        val options = PointAnnotationOptions()
            .withPoint(point)
            .withIconImage(bitmap)
        pointAnnotationManager.create(options)
    }

    private fun startRoute() {
        if (!routeShown) {
            if (selectedLocations.size < 2) {
                Toast.makeText(this, getString(R.string.rules), Toast.LENGTH_SHORT).show()
            } else {
                requestOptimizedRoute()
                canAddPoints = false
            }
        } else {
            resetMap()
        }
    }

    private fun resetMap() {
        pointAnnotationManager.deleteAll()
        polylineAnnotationManager.deleteAll()
        selectedLocations.clear()
        canAddPoints = true
        routeShown = false

        binding.btnStartRoute.text = getString(R.string.start)
        binding.btnStartRoute.setBackgroundColor(
            ContextCompat.getColor(this, android.R.color.black)
        )

        enableUserLocation()
        showAlertDialog()
    }

    private fun showAlertDialog() {
        val dialog = AlertDialog.Builder(this)
            .setTitle(getString(R.string.instructions))
            .setMessage(getString(R.string.instructions_text))
            .setPositiveButton(getString(R.string.ok)) { _, _ ->
                canAddPoints = true
            }
            .setCancelable(false)
            .show()

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(
            ContextCompat.getColor(this, R.color.black)
        )
    }
}