package app.hapi.data.api

import kotlin.test.Test
import kotlin.test.assertEquals

class ApiErrorTest {
    @Test fun gatewayHtmlIsNotShownInMessages() {
        val html = "  \n<html><head><title>500 Internal Server Error</title></head></html>"
        val error = ApiError.from(500, html)
        assertEquals("HTTP 500", error.message)
        assertEquals(html, error.body)
        assertEquals("HTTP 400: too large", ApiError.from(400, "too large").message)
    }
}
