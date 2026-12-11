package scholarshipmap

import java.nio.file.{Files, Path, Paths}
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import scala.util.control.NonFatal

/** The Windows launcher opts its loopback API into stopping its own project processes. */
final class LocalShutdown private (root: Path, powerShell: Path, script: Path) {
  private val stopping = new AtomicBoolean(false)

  def requestStop(acceptedResponse: => Unit): Unit = {
    acceptedResponse
    if (stopping.compareAndSet(false, true)) {
      val worker = new Thread(() => run(), "scholar-finder-stop")
      worker.setDaemon(true)
      worker.start()
    }
  }

  private def run(): Unit = {
    try {
      val logs = Files.createDirectories(root.resolve(".runtime").resolve("logs"))
      val process = new ProcessBuilder(powerShell.toString, "-NoProfile", "-NonInteractive", "-File", script.toString, "-LocalOnly")
        .directory(root.toFile)
        .redirectErrorStream(true)
        .redirectOutput(ProcessBuilder.Redirect.appendTo(logs.resolve("local-shutdown.log").toFile))
        .start()
      process.getOutputStream.close()
      val exitCode = process.waitFor()
      if (exitCode != 0) System.err.println(s"Local shutdown failed with exit code $exitCode. See .runtime/logs/local-shutdown.log.")
    } catch {
      case NonFatal(error) => System.err.println(s"Local shutdown could not start: ${error.getMessage}")
    } finally stopping.set(false)
  }
}

object LocalShutdown {
  private val loopbackHosts = Set("127.0.0.1", "localhost", "::1", "[::1]", "0:0:0:0:0:0:0:1")

  def forServer(root: Path, host: String): Option[LocalShutdown] = {
    if (!System.getProperty("os.name", "").startsWith("Windows") || !loopbackHosts(host.toLowerCase(Locale.ROOT))) None
    else Option(System.getenv("SM_LOCAL_STOP_POWERSHELL")).flatMap { value =>
      try {
        val powerShell = Paths.get(value)
        val project = root.toAbsolutePath.normalize()
        val script = project.resolve("scripts").resolve("Stop-Project.ps1")
        Option.when(powerShell.isAbsolute && Files.isRegularFile(powerShell) &&
          powerShell.getFileName.toString.equalsIgnoreCase("pwsh.exe") && Files.isRegularFile(script)) {
          new LocalShutdown(project, powerShell.toRealPath(), script)
        }
      } catch { case NonFatal(_) => None }
    }
  }
}
