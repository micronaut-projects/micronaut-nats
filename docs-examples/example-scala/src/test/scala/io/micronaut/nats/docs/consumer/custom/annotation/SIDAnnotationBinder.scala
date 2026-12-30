package io.micronaut.nats.docs.consumer.custom.annotation

import io.micronaut.context.annotation.Requires
// tag::imports[]
import io.micronaut.core.bind.ArgumentBinder.BindingResult
import io.micronaut.core.convert.{ArgumentConversionContext, ConversionService}
import io.micronaut.nats.bind.NatsAnnotatedArgumentBinder
import io.nats.client.Message
import jakarta.inject.Singleton
// end::imports[]

@Requires(property = "spec.name", value = "SIDSpec")
// tag::clazz[]
@Singleton // <1>
class SIDAnnotationBinder(conversionService: ConversionService) // <3>
  extends NatsAnnotatedArgumentBinder[SID]: // <2>

  override def getAnnotationType: Class[SID] = classOf[SID]

  override def bind(context: ArgumentConversionContext[Object], source: Message): BindingResult[Object] =
    val sid = source.getSID // <4>
    () => conversionService.convert(sid, context) // <5>
// end::clazz[]
