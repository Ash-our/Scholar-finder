package scholarshipmap

import java.time.Duration
import java.util.Properties
import java.util.concurrent.ExecutionException
import org.apache.kafka.clients.admin.{AdminClient, AdminClientConfig, NewTopic}
import org.apache.kafka.clients.producer.{KafkaProducer, Producer, ProducerConfig, ProducerRecord, RecordMetadata}
import org.apache.kafka.common.errors.TopicExistsException
import org.apache.kafka.common.serialization.StringSerializer
import scala.jdk.CollectionConverters._

private[scholarshipmap] object KafkaTransport {
  def ensureTopics(config: Settings, topics: Seq[String]): Unit = {
    val properties = new Properties()
    properties.setProperty(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, config.kafkaBootstrap)
    properties.setProperty(AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, "15000")
    properties.setProperty(AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, "20000")
    val admin = AdminClient.create(properties)
    try {
      val existing = admin.listTopics().names().get().asScala
      val missing = topics.distinct.filterNot(existing.contains)
      if (missing.nonEmpty) {
        val created = admin.createTopics(missing.map(new NewTopic(_, 3, 1.toShort)).asJava)
        missing.foreach { topic =>
          try created.values().get(topic).get()
          catch { case failure: ExecutionException if failure.getCause.isInstanceOf[TopicExistsException] => () }
        }
      }
    } finally admin.close(Duration.ofSeconds(5))
  }

  def producer(config: Settings): KafkaProducer[String, String] =
    new KafkaProducer[String, String](producerSettings(config))

  def producerSettings(config: Settings): Properties = {
    val properties = new Properties()
    properties.setProperty(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, config.kafkaBootstrap)
    properties.setProperty(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, classOf[StringSerializer].getName)
    properties.setProperty(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, classOf[StringSerializer].getName)
    properties.setProperty(ProducerConfig.ACKS_CONFIG, "all")
    properties.setProperty(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, "true")
    properties.setProperty(ProducerConfig.MAX_BLOCK_MS_CONFIG, "15000")
    properties.setProperty(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, "15000")
    properties.setProperty(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, "30000")
    properties
  }

  def publish(producer: Producer[String, String], topic: String, key: String, value: String): RecordMetadata =
    // Kafka's delivery deadline covers retries and broker acknowledgment. A
    // separate Future timeout can cause the caller to give up on a pending send.
    producer.send(new ProducerRecord[String, String](topic, key, value)).get()
}
