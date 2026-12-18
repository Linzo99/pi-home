package eu.kanade.tachiyomi.network

import android.content.Context
import com.dokar.quickjs.QuickJs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** scripts some sites hide their pages behind, run in QuickJS (the plugins' engine) */
@Suppress("UNUSED", "UNCHECKED_CAST")
class JavaScriptEngine(context: Context) {
    suspend fun <T> evaluate(script: String): T = withContext(Dispatchers.Default) {
        val js = QuickJs.create(Dispatchers.Default)
        try {
            js.evaluate<Any?>(script) as T
        } finally {
            js.close()
        }
    }
}
