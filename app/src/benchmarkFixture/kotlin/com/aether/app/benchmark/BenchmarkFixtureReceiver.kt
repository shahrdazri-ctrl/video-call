package com.aether.app.benchmark

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.aether.app.di.ApplicationScope
import com.aether.core.common.log.SafeLogger
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * `adb shell am broadcast -a com.aether.benchmark.action.SEED -n <package>/com.aether.app.benchmark.BenchmarkFixtureReceiver`
 * seeds [BenchmarkCorpus]. `am broadcast` blocks until [goAsync]'s result is finished and prints the result data
 * (`seeded` / `present`), which `:benchmark` checks before measuring. Guarded by `android.permission.DUMP`, which
 * only the shell (and the platform) holds.
 */
@AndroidEntryPoint
class BenchmarkFixtureReceiver : BroadcastReceiver() {
    @Inject
    lateinit var seeder: BenchmarkFixtureSeeder

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BenchmarkCorpus.ACTION_SEED) return
        val pending = goAsync()
        scope.launch {
            try {
                pending.setResult(Activity.RESULT_OK, seeder.seed(), null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SafeLogger.e(TAG, e) { "benchmark corpus seeding failed" }
                pending.setResult(Activity.RESULT_CANCELED, e.javaClass.simpleName, null)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "BenchmarkFixture"
    }
}
