package io.micronaut.nats.docs.serdes

import io.micronaut.context.annotation.Requires
// tag::imports[]
import io.micronaut.core.`type`.Argument
import io.micronaut.core.convert.ConversionService
import io.micronaut.nats.serdes.NatsMessageSerDes
import io.nats.client.Message
import jakarta.inject.Singleton
import org.jspecify.annotations.Nullable

import java.nio.charset.StandardCharsets.UTF_8
import scala.jdk.OptionConverters.*
// end::imports[]

@Requires(property = "spec.name", value = "ProductInfoSerDesSpec")
// tag::clazz[]
@Singleton // <1>
class ProductInfoSerDes(conversionService: ConversionService) // <3>
  extends NatsMessageSerDes[ProductInfo]: // <2>

  override def deserialize(message: Message, argument: Argument[ProductInfo]): ProductInfo = // <4>
    String(message.getData, UTF_8).split("\\|", -1) match
      case Array(size, rawCount, rawSealed) =>
        val productInfo =
          for
            count <- conversionService.convert(rawCount, classOf[Long]).toScala
            isSealed <- conversionService.convert(rawSealed, classOf[Boolean]).toScala
          yield ProductInfo(Option(size).filter(_ != "null"), count, isSealed)
        productInfo.orNull
      case _ => null

  override def serialize(@Nullable data: ProductInfo): Array[Byte] = // <5>
    if data == null then null
    else
      require(!data.size.exists(size => size == "null" || size.contains("|")), "The format cannot represent this size")
      s"${data.size.getOrElse("null")}|${data.count}|${data.isSealed}".getBytes(UTF_8)

  override def supports(argument: Argument[ProductInfo]): Boolean = // <6>
    argument.getType == classOf[ProductInfo]
// end::clazz[]
