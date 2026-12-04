import com.newsoftplc.guardfraud247.core.Checks
import java.io.File
import kotlin.system.exitProcess

/** Runs the core checks without Gradle or JUnit. See tools/run_core_checks.sh. */
fun main(args: Array<String>) {
    val assets = File(args.firstOrNull() ?: "android/app/src/main/assets")
    var failed = 0
    for ((name, check) in Checks.all(assets)) {
        try {
            check()
            println("PASS  $name")
        } catch (e: Throwable) {
            failed++
            println("FAIL  $name: ${e.message}")
        }
    }
    println(if (failed == 0) "All core checks passed" else "$failed check(s) failed")
    exitProcess(if (failed == 0) 0 else 1)
}
