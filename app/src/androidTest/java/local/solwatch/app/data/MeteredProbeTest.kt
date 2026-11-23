package local.solwatch.app.data

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import local.solwatch.app.service.Graph
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Compares what Android says about the active network with what the app's own metered check answers (it logs both). Changes nothing. */
@RunWith(AndroidJUnit4::class)
class MeteredProbeTest {
    @Test
    fun logWhatAndroidSaysAboutTheNetwork() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val net = cm.activeNetwork
        val caps = net?.let { cm.getNetworkCapabilities(it) }
        Log.i(
            "SolMeter",
            "activeNetwork=$net wifi=${caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)} cellular=${caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)} " +
                "notMeteredCap=${caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)} " +
                "isActiveNetworkMetered=${cm.isActiveNetworkMetered} appCheck=${Graph.isMetered(ctx)}",
        )
        // Without the ACCESS_NETWORK_STATE permission the system call throws and the app would silently answer "not metered".
        assertEquals("the app answers what Android says", cm.isActiveNetworkMetered, Graph.isMetered(ctx))
    }
}
