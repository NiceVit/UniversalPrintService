package dev.universalprint.service

import android.printservice.PrintJob
import android.printservice.PrintService
import android.printservice.PrinterDiscoverySession
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * System print service. It is bound by the Android print framework (permission BIND_PRINT_SERVICE),
 * therefore it is available to every application that prints; nothing here depends on a caller.
 */
class GutenprintPrintService : PrintService() {
    private val runners = ConcurrentHashMap<String, JobRunner>()
    private lateinit var executor: ExecutorService

    override fun onCreate() {
        super.onCreate()
        executor = Executors.newSingleThreadExecutor()
    }

    override fun onDestroy() {
        runners.values.forEach { it.cancel() }
        executor.shutdownNow()
        super.onDestroy()
    }

    override fun onCreatePrinterDiscoverySession(): PrinterDiscoverySession = DiscoverySession(this)

    override fun onPrintJobQueued(printJob: PrintJob) {
        if (!printJob.isQueued) return
        printJob.start()
        val key = printJob.id.toString()
        val runner = JobRunner(applicationContext, printJob)
        runners[key] = runner
        executor.execute {
            try {
                runner.run()
            } finally {
                runners.remove(key)
            }
        }
    }

    override fun onRequestCancelPrintJob(printJob: PrintJob) {
        runners[printJob.id.toString()]?.cancel()
        try {
            printJob.cancel()
        } catch (e: IllegalStateException) {
            // already finished
        }
    }
}
