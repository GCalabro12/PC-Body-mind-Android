package club.practicaintegral.pasos

import android.app.Activity
import android.content.Context
import android.os.Build
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Pasos de hoy según Samsung Health (leídos de Health Connect). Solo se leen con la app delante.
 * No sustituyen a los nuestros: se enseñan al lado para compararlos.
 */
object HealthSteps {
    private const val SAMSUNG = "com.sec.android.app.shealth"
    private val PERMS = setOf(HealthPermission.getReadPermission(StepsRecord::class))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var state = "?"   // ok · permiso · no (sin Health Connect) · error
    @Volatile private var steps = -1L   // -1: Samsung Health aún no ha mandado nada hoy
    @Volatile private var day = ""
    @Volatile private var at = 0L

    private fun available(c: Context): Boolean =
        try { HealthConnectClient.getSdkStatus(c) == HealthConnectClient.SDK_AVAILABLE } catch (e: Throwable) { false }

    @JvmStatic
    fun refresh(context: Context) {
        val c = context.applicationContext
        if (!available(c)) { state = "no"; return }
        scope.launch {
            try {
                val client = HealthConnectClient.getOrCreate(c)
                if (!client.permissionController.getGrantedPermissions().containsAll(PERMS)) { state = "permiso"; return@launch }
                val today = LocalDate.now()
                val res = client.aggregate(
                    AggregateRequest(
                        metrics = setOf(StepsRecord.COUNT_TOTAL),
                        timeRangeFilter = TimeRangeFilter.between(today.atStartOfDay(), LocalDateTime.now()),
                        dataOriginFilter = setOf(DataOrigin(SAMSUNG))
                    )
                )
                steps = res[StepsRecord.COUNT_TOTAL] ?: -1L
                day = today.toString()
                at = System.currentTimeMillis()
                state = "ok"
            } catch (e: Throwable) {
                state = "error"
            }
        }
    }

    @JvmStatic
    fun json(): String {
        val fresh = day == LocalDate.now().toString()
        return JSONObject().put("state", state).put("steps", if (fresh) steps else -1L).put("at", at).toString()
    }

    /** Abre la ventana de permisos de Health Connect. */
    @JvmStatic
    fun ask(a: Activity, code: Int) {
        if (!available(a)) return
        try {
            if (Build.VERSION.SDK_INT >= 34) a.requestPermissions(PERMS.toTypedArray(), code)
            else a.startActivityForResult(PermissionController.createRequestPermissionResultContract().createIntent(a, PERMS), code)
        } catch (e: Throwable) {
            state = "error"
        }
    }
}
