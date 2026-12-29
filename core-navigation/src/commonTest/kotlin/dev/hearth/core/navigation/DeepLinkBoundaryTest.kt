package dev.hearth.core.navigation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class DeepLinkBoundaryTest {
    private val id = "05f38811-e499-43c8-930f-cafb39ffdd82"

    @Test
    fun everyDocumentedRootAndEditorRouteParsesWithoutExecutionArguments() {
        val roots =
            mapOf(
                "home" to Screen.HOME,
                "library" to Screen.LIBRARY,
                "jobs" to Screen.JOBS,
                "settings" to Screen.SETTINGS,
                "templates" to Screen.TEMPLATES,
                "workflows" to Screen.WORKFLOWS,
            )
        roots.forEach { (route, screen) ->
            val link =
                assertIs<DeepLinkResult.Accepted>(DeepLinkParser.parse("hearth://$route")).link
            assertEquals(DeepLink(Destination(screen)), link)
        }
        mapOf("photo" to Screen.PHOTO, "video" to Screen.VIDEO).forEach { (route, screen) ->
            val link =
                assertIs<DeepLinkResult.Accepted>(
                        DeepLinkParser.parse("hearth://project/$id/$route")
                    )
                    .link
            assertEquals(DeepLink(Destination(screen, id)), link)
        }
    }

    @Test
    fun nestedUrlIsDecodedExactlyOnceAndSignedQueryBytesArePreserved() {
        val link =
            assertIs<DeepLinkResult.Accepted>(
                    DeepLinkParser.parse(
                        "hearth://intake?url=https%3A%2F%2Fexample.com%3A443%2Fwatch%3Ftoken%3Da%252Bb%252Fz%253D%26title%3D%25D8%25B3"
                    )
                )
                .link
        assertEquals(
            "https://example.com:443/watch?token=a%2Bb%2Fz%3D&title=%D8%B3",
            link.intakeUrl,
        )
        assertEquals(Destination(Screen.LINK_INTAKE), link.destination)
    }

    @Test
    fun invalidNestedFragmentsPortsAndPercentEscapesAreRejected() {
        listOf(
                "https://host/path#fragment",
                "https://host:+443/path",
                "https://host:0",
                "https://host:65536",
                "https://host/path%+A",
                "https://host/path%-1",
                "https://host/path%G0",
                "https://host/path%0",
            )
            .forEach { assertIs<DeepLinkResult.Rejected>(DeepLinkParser.sharedUrl(it), it) }
        assertIs<DeepLinkResult.Rejected>(
            DeepLinkParser.parse("hearth://intake?url=https%3A%2F%2Fhost%2F%23fragment")
        )
    }

    @Test
    fun malformedPathsControlsAndUtf8NeverEscapeTheParser() {
        listOf(
                "hearth://home/",
                "hearth://user@home",
                "hearth://home:80",
                "hearth://%68ome",
                "hearth://project/$id/../photo",
                "hearth://project/$id/photo?panel=crop&%70anel=export",
                "hearth://intake?url=https%3A%2F%2Fhost%2F%C0%AF",
                "hearth://intake?url=https%3A%2F%2Fhost%2F%ED%A0%80",
                "hearth://intake?url=https%3A%2F%2Fhost%2F%F4%90%80%80",
                "hearth://intake?url=https%3A%2F%2Fhost%2F%00",
                "hearth://intake?url=https%3A%2F%2Fhost%2F%-1",
                "hearth://home\n",
                "hearth://intake?url=" + "a".repeat(4096),
            )
            .forEach { assertIs<DeepLinkResult.Rejected>(DeepLinkParser.parse(it), it) }
    }

    @Test
    fun sharingRequiresOneBoundedWebUrlRatherThanProseOrExecutableSchemes() {
        listOf(
                "file:///tmp/a",
                "content://provider/a",
                "javascript:alert(1)",
                "See https://host/a",
                "https://host/a https://other/b",
                "https://user:pass@host/a",
                "https://[::1]/a",
                "https://مثال.اختبار/a",
                " ".repeat(4096) + "https://host",
            )
            .forEach { assertIs<DeepLinkResult.Rejected>(DeepLinkParser.sharedUrl(it), it) }
        assertEquals(
            "https://host/a",
            assertIs<DeepLinkResult.Accepted>(DeepLinkParser.sharedUrl(" https://host/a "))
                .link
                .intakeUrl,
        )
    }

    @Test
    fun controlDelimitedSharesAndEscapedUrlControlsCannotBecomeIntakeDrafts() {
        listOf(
                "\nhttps://host/a",
                "https://host/a\r\n",
                "\thttps://host/a\t",
                "https://host/path%00",
                "https://host/path%0a",
                "https://host/path?token=%0D%0A",
                "https://host/path%7f",
            )
            .forEach { assertIs<DeepLinkResult.Rejected>(DeepLinkParser.sharedUrl(it), it) }

        listOf(
                "hearth://intake?url=https%3A%2F%2Fhost%2Fpath%2500",
                "hearth://intake?url=https%3A%2F%2Fhost%2Fpath%3Ftoken%3D%250d",
            )
            .forEach { assertIs<DeepLinkResult.Rejected>(DeepLinkParser.parse(it), it) }

        // Percent-escaped signed parameters are otherwise retained without a second decode.
        val accepted =
            assertIs<DeepLinkResult.Accepted>(
                DeepLinkParser.sharedUrl(" https://host/path?token=a%2Bb%2Fz%3D ")
            )
        assertEquals("https://host/path?token=a%2Bb%2Fz%3D", accepted.link.intakeUrl)
    }
}
