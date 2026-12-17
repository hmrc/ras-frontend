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

import models.{ConnectorFailure, FailureReason}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.MDC
import uk.gov.hmrc.http.{GatewayTimeoutException, HeaderCarrier, HeaderNames, RequestId}

class LogHelperSpec extends AnyWordSpec with Matchers {

  private val tag    = "[TestConnector][testMethod]"
  private val userId = "A123456"
  private val cause  = new GatewayTimeoutException("GET of 'http://localhost/residency-status' timed out")

  private val noRequestId: HeaderCarrier            = HeaderCarrier()
  implicit private val withRequestId: HeaderCarrier = HeaderCarrier(requestId = Some(RequestId("govuk-tax-test")))

  "requestId" should {
    "be requestId=<value> when the HeaderCarrier has one" in {
      LogHelper.formatRequestId(withRequestId) shouldBe "requestId=govuk-tax-test"
    }

    "be empty when the HeaderCarrier has none" in {
      LogHelper.formatRequestId(noRequestId) shouldBe ""
    }
  }

  "successText" should {

    "contain the tag, outcome and userId, followed by the details" in {
      LogHelper.successText(tag, userId, "status=200 fileName=results.csv") shouldBe
        s"$tag outcome=SUCCESS userId=$userId status=200 fileName=results.csv requestId=govuk-tax-test"
    }

    "not leave a trailing space when there are no details" in {
      LogHelper.successText(tag, userId) shouldBe
        s"$tag outcome=SUCCESS userId=$userId requestId=govuk-tax-test"
    }
  }

  "failureText" should {

    "contain only the tag, outcome, reason and userId when nothing else is set" in {
      LogHelper.failureText(tag, userId, ConnectorFailure(FailureReason.TOO_MANY_REQUESTS))(noRequestId) shouldBe
        s"$tag outcome=FAILURE reason=TOO_MANY_REQUESTS userId=$userId"
    }

    "put the message straight after the tag" in {
      val failure = ConnectorFailure(FailureReason.MATCHING_FAILED, status = Some(403))

      LogHelper.failureText(tag, userId, failure, "Member not found")(noRequestId) shouldBe
        s"$tag Member not found outcome=FAILURE reason=MATCHING_FAILED userId=$userId status=403"
    }

    "include every field, in order, when everything is set" in {
      val failure = ConnectorFailure(
        FailureReason.INVALID_RESPONSE,
        status = Some(200),
        parseErrors = Some("/nino: error.path.missing"),
        cause = Some(cause)
      )

      LogHelper.failureText(tag, userId, failure, "Response json did not match expected format")(
        withRequestId
      ) shouldBe
        s"$tag Response json did not match expected format outcome=FAILURE reason=INVALID_RESPONSE userId=$userId " +
        "requestId=govuk-tax-test status=200 parseErrors=/nino: error.path.missing " +
        "cause=GatewayTimeoutException"
    }

    "log the cause's type but not its message" in {
      val failure = ConnectorFailure(FailureReason.TIMEOUT, cause = Some(cause))

      LogHelper.failureText(tag, userId, failure)(noRequestId) shouldBe
        s"$tag outcome=FAILURE reason=TIMEOUT userId=$userId cause=GatewayTimeoutException"
    }

    "collapse newlines so the failure stays on one log line" in {
      val failure = ConnectorFailure(FailureReason.INTERNAL_SERVER_ERROR, status = Some(500))

      LogHelper.failureText(tag, userId, failure, "first line\nsecond line")(noRequestId) shouldBe
        s"$tag first line second line outcome=FAILURE reason=INTERNAL_SERVER_ERROR userId=$userId status=500"
    }
  }

  "isValidCorrelationId" should {
    "accept a UUID" in {
      LogHelper.isValidCorrelationId("123e4567-e89b-12d3-a456-426614174000") shouldBe true
    }

    "reject anything that is not a UUID" in {
      LogHelper.isValidCorrelationId("not-a-uuid") shouldBe false
      LogHelper.isValidCorrelationId("")           shouldBe false
    }
  }

  "getOrCreateCorrelationId" should {
    val validId = "123e4567-e89b-12d3-a456-426614174000"

    "reuse a valid correlation id already on the HeaderCarrier (extraHeaders)" in {
      val hc = HeaderCarrier(extraHeaders = Seq(LogHelper.correlationIdHeader -> validId))
      LogHelper.getOrCreateCorrelationId(hc) shouldBe validId
    }

    "reuse a valid correlation id already on the HeaderCarrier (otherHeaders)" in {
      val hc = HeaderCarrier(otherHeaders = Seq(LogHelper.correlationIdHeader -> validId))
      LogHelper.getOrCreateCorrelationId(hc) shouldBe validId
    }

    "match the header name case-insensitively" in {
      val hc = HeaderCarrier(otherHeaders = Seq("correlationid" -> validId))
      LogHelper.getOrCreateCorrelationId(hc) shouldBe validId
    }

    "generate a new valid id when the carrier has none" in {
      LogHelper.getOrCreateCorrelationId(HeaderCarrier()) should fullyMatch regex
        "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"
    }

    "generate a new id when the existing one is not in the expected format" in {
      val hc = HeaderCarrier(otherHeaders = Seq(LogHelper.correlationIdHeader -> "not-a-uuid"))
      LogHelper.getOrCreateCorrelationId(hc) should not be "not-a-uuid"
    }
  }

  "ensureCorrelationId" should {
    val validId = "123e4567-e89b-12d3-a456-426614174000"

    "add a correlation id to extraHeaders when the carrier has none" in {
      val result = LogHelper.ensureCorrelationId(HeaderCarrier())
      result.extraHeaders.count { case (k, _) => k.equalsIgnoreCase(LogHelper.correlationIdHeader) } shouldBe 1
    }

    "leave an already valid carrier unchanged (no duplicate header)" in {
      val hc     = HeaderCarrier(extraHeaders = Seq(LogHelper.correlationIdHeader -> validId))
      val result = LogHelper.ensureCorrelationId(hc)

      result                                                                                         shouldBe hc
      result.extraHeaders.count { case (k, _) => k.equalsIgnoreCase(LogHelper.correlationIdHeader) } shouldBe 1
    }

    "not add a duplicate when a valid id is already in otherHeaders" in {
      val hc     = HeaderCarrier(otherHeaders = Seq(LogHelper.correlationIdHeader -> validId))
      val result = LogHelper.ensureCorrelationId(hc)

      result shouldBe hc
    }

    "be idempotent" in {
      val once  = LogHelper.ensureCorrelationId(HeaderCarrier())
      val twice = LogHelper.ensureCorrelationId(once)

      twice.extraHeaders.count { case (k, _) => k.equalsIgnoreCase(LogHelper.correlationIdHeader) } shouldBe 1
    }
  }

  "withMdc" should {

    "populate userId, requestId and correlationId in the MDC while the block runs" in {
      MDC.clear()
      val correlationId = "corr-123"

      LogHelper.withMdc(userId, Some(correlationId)) {
        MDC.get(LogHelper.userIdMdcKey)        shouldBe userId
        MDC.get(LogHelper.requestIdMdcKey)     shouldBe "govuk-tax-test"
        MDC.get(LogHelper.correlationIdMdcKey) shouldBe correlationId
      }(withRequestId)
    }

    "remove the keys it added once the block completes" in {
      MDC.clear()

      LogHelper.withMdc(userId, Some("corr-123"))(())(withRequestId)

      Option(MDC.get(LogHelper.userIdMdcKey))        shouldBe None
      Option(MDC.get(LogHelper.requestIdMdcKey))     shouldBe None
      Option(MDC.get(LogHelper.correlationIdMdcKey)) shouldBe None
    }

    "remove the keys it added even when the block throws" in {
      MDC.clear()

      intercept[RuntimeException] {
        LogHelper.withMdc(userId, Some("corr-123"))(throw new RuntimeException("boom"))(withRequestId)
      }

      Option(MDC.get(LogHelper.userIdMdcKey))        shouldBe None
      Option(MDC.get(LogHelper.correlationIdMdcKey)) shouldBe None
    }

    "leave a value owned upstream intact and not remove it" in {
      MDC.clear()
      MDC.put(HeaderNames.xRequestId, "upstream-request-id")

      LogHelper.withMdc(userId, Some("corr-123")) {
        MDC.get(LogHelper.requestIdMdcKey) shouldBe "upstream-request-id"
      }(withRequestId)

      // the upstream requestId is untouched, but keys withMdc added are cleaned up
      MDC.get(HeaderNames.xRequestId)                shouldBe "upstream-request-id"
      Option(MDC.get(LogHelper.correlationIdMdcKey)) shouldBe None
      MDC.clear()
    }

    "not set a correlationId when none is provided" in {
      MDC.clear()

      LogHelper.withMdc(userId, None) {
        Option(MDC.get(LogHelper.correlationIdMdcKey)) shouldBe None
        MDC.get(LogHelper.userIdMdcKey)                shouldBe userId
      }(noRequestId)
    }
  }

}
