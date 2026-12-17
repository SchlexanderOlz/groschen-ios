package org.groschen.spar.http

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Behaviour of the SPAR transports against a real loopback socket, recorded from the OkHttp transports before
 * they were replaced by the Ktor ones. Every line is `scenario|outcome`.
 */
class TransportBehaviourTest {

    /** Scenario -> why the Ktor transport differs from the recorded OkHttp behaviour, and what it does instead. */
    private class Difference(val reason: String, val actual: String)

    private val knownDifferences = mapOf(
        "gzip" to Difference(
            "header names arrive in lower case",
            """status=200 headers=content-type=application/json body='{"ü":"€"}' acceptEncoding=gzip""",
        ),
        "status and headers" to Difference(
            "header names arrive in lower case, so X-A and x-a are one header and the last value (2) wins",
            "status=500 headers=content-length=4,date=Wed, 21 Oct 2015 07:28:00 GMT,x-a=2,x-b=2,x-empty=,x-remaining-requests=7 body='boom'",
        ),
        "401" to Difference(
            "header names arrive in lower case",
            "status=401 headers=content-length=0,www-authenticate=Basic realm=\"x\" body='' requests=1",
        ),
    )

    private val recorded: Map<String, String> = """
            redirect GET 300|200 'done' requests=[GET /start body=0 ct=null, GET /target body=0 ct=null]
            redirect GET 301|200 'done' requests=[GET /start body=0 ct=null, GET /target body=0 ct=null]
            redirect GET 302|200 'done' requests=[GET /start body=0 ct=null, GET /target body=0 ct=null]
            redirect GET 303|200 'done' requests=[GET /start body=0 ct=null, GET /target body=0 ct=null]
            redirect GET 307|200 'done' requests=[GET /start body=0 ct=null, GET /target body=0 ct=null]
            redirect GET 308|200 'done' requests=[GET /start body=0 ct=null, GET /target body=0 ct=null]
            redirect POST 300|200 'done' requests=[POST /start body=7 ct=application/json; charset=utf-8, GET /target body=0 ct=null]
            redirect POST 301|200 'done' requests=[POST /start body=7 ct=application/json; charset=utf-8, GET /target body=0 ct=null]
            redirect POST 302|200 'done' requests=[POST /start body=7 ct=application/json; charset=utf-8, GET /target body=0 ct=null]
            redirect POST 303|200 'done' requests=[POST /start body=7 ct=application/json; charset=utf-8, GET /target body=0 ct=null]
            redirect POST 307|200 'done' requests=[POST /start body=7 ct=application/json; charset=utf-8, POST /target body=7 ct=application/json; charset=utf-8]
            redirect POST 308|200 'done' requests=[POST /start body=7 ct=application/json; charset=utf-8, POST /target body=7 ct=application/json; charset=utf-8]
            redirect DELETE 300|200 'done' requests=[DELETE /start body=0 ct=null, GET /target body=0 ct=null]
            redirect DELETE 301|200 'done' requests=[DELETE /start body=0 ct=null, GET /target body=0 ct=null]
            redirect DELETE 302|200 'done' requests=[DELETE /start body=0 ct=null, GET /target body=0 ct=null]
            redirect DELETE 303|200 'done' requests=[DELETE /start body=0 ct=null, GET /target body=0 ct=null]
            redirect DELETE 307|200 'done' requests=[DELETE /start body=0 ct=null, DELETE /target body=0 ct=null]
            redirect DELETE 308|200 'done' requests=[DELETE /start body=0 ct=null, DELETE /target body=0 ct=null]
            redirect form 302|200 'done' requests=[POST /start body=3, GET /target body=0]
            redirect to other host keeps|[GET /start auth=Bearer t, GET /other auth=null]
            redirect without Location|302 requests=1
            redirect loop|threw requests=21
            redirect to ftp|302 requests=1
            cookies sent|[null, null, null, null, null, null]
            gzip|status=200 headers=Content-Type=application/json body='{"ü":"€"}' acceptEncoding=gzip
            body utf8 no charset|20ac e4 fc
            body utf8 no content type|20ac e4 fc
            body utf8 declared|20ac e4 fc
            body latin1 declared|e4 fc 41
            body latin1 declared quoted upper|e4 41
            body utf16 declared|6100 ac20
            body unknown charset|20ac e4 fc
            body utf8 bom|41
            body utf16le bom no charset|41
            body utf16be bom latin1 declared|41
            body invalid utf8|41 fffd 41 fffd 42
            body truncated utf8|41 fffd
            body empty|
            status and headers|status=500 headers=Content-Length=4,Date=Wed, 21 Oct 2015 07:28:00 GMT,X-A=1,X-B=2,X-Empty=,X-Remaining-Requests=7,x-a=2 body='boom'
            204|status=204 headers= body=''
            401|status=401 headers=Content-Length=0,WWW-Authenticate=Basic realm="x" body='' requests=1
            refused|threw
            wire 0|Accept-Encoding: gzip | Accept: application/json | Connection: Keep-Alive | Content-Length: 12 | Content-Type: application/x-www-form-urlencoded; charset=utf-8 | Host: <host> | POST /accounts.getJWT HTTP/1.1 | User-Agent: Groschen/0.1 (Independent Companion) | apikey: K || body=a=b&c=%C3%A4
            wire 1|Accept-Encoding: gzip | Accept: application/json | Authorization: Bearer t | Connection: Keep-Alive | GET /m/v9/x?q=1 HTTP/1.1 | Host: <host> | SP-App-Language: de | SP-App-Version: 27.0.0 | SP-Device-OS-Type: Android | User-Agent: Groschen/0.1 (Independent Companion) || body=
            wire 2|Accept-Encoding: gzip | Accept: application/json | Authorization: Bearer t | Connection: Keep-Alive | DELETE /m/v9/x HTTP/1.1 | Host: <host> | SP-App-Language: de | SP-App-Version: 27.0.0 | SP-Device-OS-Type: Android | User-Agent: Groschen/0.1 (Independent Companion) || body=
            wire 3|Accept-Encoding: gzip | Accept: application/json | Authorization: Bearer t | Connection: Keep-Alive | Content-Length: 10 | Content-Type: application/json; charset=utf-8 | Host: <host> | POST /m/v9/x HTTP/1.1 | SP-App-Language: de | SP-App-Version: 27.0.0 | SP-Device-OS-Type: Android | User-Agent: Groschen/0.1 (Independent Companion) || body={"a":"ä"}
            wire 4|Accept-Encoding: gzip | Accept: application/json | Authorization: Bearer t | Connection: Keep-Alive | Content-Length: 0 | Content-Type: application/json; charset=utf-8 | Host: <host> | POST /m/v9/x HTTP/1.1 | SP-App-Language: de | SP-App-Version: 27.0.0 | SP-Device-OS-Type: Android | User-Agent: Groschen/0.1 (Independent Companion) || body=
            wire 5|Accept-Encoding: gzip | Accept: application/json | Authorization: Bearer t | Connection: Keep-Alive | Content-Length: 0 | Content-Type: application/json; charset=utf-8 | Host: <host> | PUT /m/v9/x HTTP/1.1 | SP-App-Language: de | SP-App-Version: 27.0.0 | SP-Device-OS-Type: Android | User-Agent: Groschen/0.1 (Independent Companion) || body=
            wire 6|Accept-Encoding: gzip | Accept: application/json | Authorization: Bearer t | Connection: Keep-Alive | Content-Length: 0 | Content-Type: application/json; charset=utf-8 | Host: <host> | POST /m/v9/x HTTP/1.1 | SP-App-Language: de | SP-App-Version: 27.0.0 | SP-Device-OS-Type: Android | User-Agent: Groschen/0.1 (Independent Companion) || body=
            wire 7|Accept-Encoding: gzip | Accept: application/json | Authorization: Bearer t | Connection: Keep-Alive | Content-Length: 7 | Content-Type: application/json; charset=utf-8 | Host: <host> | PATCH /m/v9/x HTTP/1.1 | SP-App-Language: de | SP-App-Version: 27.0.0 | SP-Device-OS-Type: Android | User-Agent: Groschen/0.1 (Independent Companion) || body={"b":2}
            wire 8|Accept-Encoding: gzip | Accept: application/json | Authorization: Bearer t | Connection: Keep-Alive | GET /m/v9/a%20b/%C3%A4?x=a%20b&y=%C3%A4 HTTP/1.1 | Host: <host> | SP-App-Language: de | SP-App-Version: 27.0.0 | SP-Device-OS-Type: Android | User-Agent: Groschen/0.1 (Independent Companion) || body=
    """.trimIndent().lines().filter { it.isNotBlank() }.associate { it.substringBefore('|') to it.substringAfter('|') }

    @Test
    fun transportsBehaveAsTheOkHttpOnesDid() {
        val actual = runBehaviourMatrix()
        assertEquals(recorded.keys, actual.keys)
        val mismatches = recorded.filter { (k, v) -> k !in knownDifferences && actual[k] != v }
            .map { (k, v) -> "$k\n  recorded: $v\n  actual:   ${actual[k]}" }
        assertEquals(emptyList<String>(), mismatches)
        for ((k, d) in knownDifferences) {
            assertEquals(d.actual, actual[k], "$k: ${d.reason}")
            assertEquals(true, recorded[k] != actual[k], "$k no longer differs: ${d.reason}")
        }
    }
}
