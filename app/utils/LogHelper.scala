/*
 * Copyright 2026 HM Revenue & Customs
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package utils

import models.ConnectorFailure
import org.slf4j.MDC
import uk.gov.hmrc.http.{HeaderCarrier, HeaderNames}

import java.util.UUID
import scala.util.matching.Regex

object LogHelper {

  /** Generates a new correlation ID for each downstream flow, used in HTTP headers and MDC logging
   * propagated using correlationIdHeader and logged with correlationIdMdcKey
   */
  def newCorrelationId: String = UUID.randomUUID().toString

  // MDC keys — available as searchable fields in Kibana.
  // requestId uses the X-Request-ID already set by bootstrap’s MDCFilter.
  val requestIdMdcKey: String     = HeaderNames.xRequestId
  val userIdMdcKey: String        = "userId"
  val correlationIdMdcKey: String = "correlationId"

  // header used to propagate the correlation id to downstream (RAS-API) calls
  val correlationIdHeader: String = "CorrelationId"

  // Only UUID-formatted correlation IDs are accepted - others are replaced
  private val correlationIdFormat: Regex =
    "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$".r

  def isValidCorrelationId(id: String): Boolean = correlationIdFormat.matches(id)

  /** Reuses a valid correlation ID from the HeaderCarrier
   * Generates a new UUID if none is found or the existing value is invalid
   */
  def getOrCreateCorrelationId(implicit hc: HeaderCarrier): String =
    (hc.otherHeaders ++ hc.extraHeaders)
      .collectFirst { case (key, value) if key.equalsIgnoreCase(correlationIdHeader) => value }
      .filter(isValidCorrelationId)
      .getOrElse(newCorrelationId)

  /** Ensures the HeaderCarrier has a valid correlation ID, adding one to extraHeaders if needed
   * Returns the original carrier if a valid ID already exists
   */
  def ensureCorrelationId(implicit hc: HeaderCarrier): HeaderCarrier =
    if (
      (hc.otherHeaders ++ hc.extraHeaders)
        .exists { case (key, value) => key.equalsIgnoreCase(correlationIdHeader) && isValidCorrelationId(value) }
    ) hc
    else hc.withExtraHeaders(correlationIdHeader -> getOrCreateCorrelationId)

  def formatRequestId(hc: HeaderCarrier): String = hc.requestId.map(id => s"requestId=${id.value}").getOrElse("")

  /** Runs the block with userId, requestId and correlationId in the MDC so they are included in each log entry
   * Existing values are kept unchanged, and only values added by this call are removed afterwards
   */
  def withMdc[A](userId: String, correlationId: Option[String])(block: => A)(implicit hc: HeaderCarrier): A = {
    def putIfAbsent(key: String, value: String): Boolean =
      if (value.nonEmpty && Option(MDC.get(key)).forall(_.isBlank)) {
        MDC.put(key, value)
        true
      } else false

    val added: List[String] = List(
      Option.when(putIfAbsent(userIdMdcKey, userId))(userIdMdcKey),
      hc.requestId.flatMap(id => Option.when(putIfAbsent(requestIdMdcKey, id.value))(requestIdMdcKey)),
      correlationId.flatMap(id => Option.when(putIfAbsent(correlationIdMdcKey, id))(correlationIdMdcKey))
    ).flatten

    try block
    finally added.foreach(MDC.remove)
  }

  def successText(tag: String, userId: String, details: String = "")(implicit hc: HeaderCarrier): String =
    s"$tag outcome=SUCCESS userId=$userId $details ${formatRequestId(hc)}".trimWhitespace

  def failureText(tag: String, userId: String, failure: ConnectorFailure, message: String = "")(implicit
    hc: HeaderCarrier
  ): String = {

    val status      = failure.status.map(s => s"status=$s").getOrElse("")
    val parseErrors = failure.parseErrors.map(e => s"parseErrors=$e").getOrElse("")
    val cause       = failure.cause.map(c => s"cause=${c.getClass.getSimpleName}").getOrElse("")

    (s"$tag $message outcome=FAILURE reason=${failure.reason} userId=$userId ${formatRequestId(hc)} $status " +
      s"$parseErrors $cause").trimWhitespace
  }

  extension (s: String) {
    def trimWhitespace: String = s.replaceAll("\\s+", " ").trim
  }

}
