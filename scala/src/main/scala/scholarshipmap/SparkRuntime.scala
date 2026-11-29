package scholarshipmap

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths}
import java.security.MessageDigest
import org.apache.spark.sql.SparkSession

/** The JVM process is the Spark driver; no Python gateway or Python workers are used. */
object SparkRuntime {
  def sha256(bytes: Array[Byte]): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).map(b => f"${b & 0xff}%02x").mkString

  def sha256(text: String): String = sha256(text.getBytes(StandardCharsets.UTF_8))

  def session(config: Settings, name: String, withConnectors: Boolean = true): SparkSession = {
    val nativeHome = config.root.resolve(".runtime/hadoop")
    if (Files.exists(nativeHome.resolve("bin/winutils.exe")))
      System.setProperty("hadoop.home.dir", nativeHome.toAbsolutePath.toString)
    val builder = SparkSession.builder().master(config.sparkMaster).appName(name)
      .config("spark.sql.shuffle.partitions", "2")
      .config("spark.sql.session.timeZone", "UTC")
      .config("spark.driver.host", "127.0.0.1")
      .config("spark.driver.bindAddress", "127.0.0.1")
      .config("spark.ui.enabled", "false")
    if (withConnectors) {
      builder.config("spark.mongodb.read.connection.uri", config.mongoUri)
      builder.config("spark.mongodb.write.connection.uri", config.mongoUri)
    }
    val spark = builder.getOrCreate()
    require(spark.version == "4.0.3", s"Expected Spark 4.0.3, found ${spark.version}")
    spark.sparkContext.setLogLevel("WARN")
    spark
  }

  // Only strings are captured in distributed closures. java.nio.Path, contained
  // by Settings, is not serializable on every supported JVM/platform.
  def repository(uri: String, database: String): MongoRepository =
    new MongoRepository(Settings.load().copy(mongoUri = uri, mongoDatabase = database))

  def demoConfig(config: Settings): Settings = config.copy(
    mongoDatabase = if (config.mongoDatabase.endsWith("_demo")) config.mongoDatabase else config.mongoDatabase + "_demo",
    kafkaTopic = if (config.kafkaTopic.endsWith(".demo")) config.kafkaTopic else config.kafkaTopic + ".demo"
  )
}
