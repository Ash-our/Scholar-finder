package scholarshipmap

import java.nio.file.{Files, Path, Paths}
import scala.jdk.CollectionConverters._

final case class Settings(
    root: Path = Paths.get("").toAbsolutePath.normalize(),
    mongoUri: String = "mongodb://127.0.0.1:27017",
    mongoDatabase: String = "scholarshipmap",
    kafkaBootstrap: String = "127.0.0.1:9092",
    kafkaTopic: String = "scholarships.raw",
    checkpointDir: String = "data/checkpoints",
    collectorInterval: Int = 21600,
    requestDelay: Double = 1.0,
    corsOrigins: String = "http://127.0.0.1:5173,http://localhost:5173",
    sparkMaster: String = "local[2]"
) extends Serializable

object Settings {
  def load(): Settings = {
    val root = Paths.get(sys.env.getOrElse("SM_ROOT", "")).toAbsolutePath.normalize()
    val dotenv = root.resolve(".env")
    val local = if (Files.isRegularFile(dotenv)) Files.readAllLines(dotenv).asScala.flatMap { line =>
      val clean = line.trim
      if (clean.isEmpty || clean.startsWith("#") || !clean.contains("=")) None
      else {
        val pair = clean.split("=", 2)
        val raw = pair(1).trim
        val value = if (raw.length >= 2 && ((raw.head == '"' && raw.last == '"') || (raw.head == '\'' && raw.last == '\''))) raw.substring(1, raw.length - 1) else raw
        Some(pair(0).trim -> value)
      }
    }.toMap else Map.empty[String, String]
    def value(name: String, fallback: String): String = sys.env.get(name).orElse(local.get(name)).getOrElse(fallback)
    Settings(root, value("SM_MONGO_URI", "mongodb://127.0.0.1:27017"),
      value("SM_MONGO_DATABASE", "scholarshipmap"), value("SM_KAFKA_BOOTSTRAP", "127.0.0.1:9092"),
      value("SM_KAFKA_TOPIC", "scholarships.raw"), value("SM_CHECKPOINT_DIR", "data/checkpoints"),
      value("SM_COLLECTOR_INTERVAL", "21600").toInt, value("SM_REQUEST_DELAY", "1.0").toDouble,
      value("SM_CORS_ORIGINS", "http://127.0.0.1:5173,http://localhost:5173"), value("SM_SPARK_MASTER", "local[2]"))
  }
}
