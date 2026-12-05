package com.example

import android.net.Uri
import com.example.webview.UriAction
import com.example.webview.UrlPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UrlPolicyTest {

    @Test
    fun `allows primary https rocketinternet domain in WebView`() {
        val action = UrlPolicy.classifyUri(Uri.parse("https://rocketinternet.ispdigital.cloud/dashboard"))
        assertTrue(action is UriAction.LoadInWebView)
    }

    @Test
    fun `allows trusted ispdigital subdomain over https in WebView`() {
        val action = UrlPolicy.classifyUri(Uri.parse("https://billing.ispdigital.cloud/invoice/42"))
        assertTrue(action is UriAction.LoadInWebView)
    }

    @Test
    fun `blocks cleartext http urls`() {
        val action = UrlPolicy.classifyUri(Uri.parse("http://rocketinternet.ispdigital.cloud/login"))
        assertTrue(action is UriAction.BlockUnsafe)
        assertFalse(UrlPolicy.isAllowedHttpsUrl("http://rocketinternet.ispdigital.cloud/login"))
    }

    @Test
    fun `blocks javascript and file schemes`() {
        assertTrue(UrlPolicy.classifyUri(Uri.parse("javascript:alert(1)")) is UriAction.BlockUnsafe)
        assertTrue(UrlPolicy.classifyUri(Uri.parse("file:///etc/passwd")) is UriAction.BlockUnsafe)
    }

    @Test
    fun `routes whatsapp phone and email links to external apps`() {
        assertTrue(UrlPolicy.classifyUri(Uri.parse("https://wa.me/8801700000000")) is UriAction.OpenExternalApp)
        assertTrue(UrlPolicy.classifyUri(Uri.parse("whatsapp://send?text=Hello")) is UriAction.OpenExternalApp)
        assertTrue(UrlPolicy.classifyUri(Uri.parse("tel:+8801700000000")) is UriAction.OpenExternalApp)
        assertTrue(UrlPolicy.classifyUri(Uri.parse("mailto:support@rocketisp.example")) is UriAction.OpenExternalApp)
    }

    @Test
    fun `routes unrelated https links to external browser`() {
        val action = UrlPolicy.classifyUri(Uri.parse("https://example.com/docs"))
        assertTrue(action is UriAction.OpenExternalBrowser)
    }

    @Test
    fun `identifies login urls and keeps bill payment url https`() {
        assertTrue(UrlPolicy.isLoginPageUrl(UrlPolicy.USER_PORTAL_LOGIN_URL))
        assertTrue(UrlPolicy.isLoginPageUrl("https://rocketinternet.ispdigital.cloud/login"))
        assertTrue(UrlPolicy.isLoginPageUrl("https://rocketinternet.ispdigital.cloud/Account/LogOn?ReturnUrl=%2FMACResellerClient%2FIndex"))
        assertTrue(UrlPolicy.isLoginPageUrl("https://rocketinternet.ispdigital.cloud/Account?ReturnUrl=%2FMACResellerClient%2FIndex"))
        assertTrue(UrlPolicy.isLoginPageUrl("https://rocketinternet.ispdigital.cloud/auth/signin"))
        assertFalse(UrlPolicy.isLoginPageUrl(UrlPolicy.BILL_PAYMENT_URL))
        assertFalse(UrlPolicy.isLoginPageUrl(UrlPolicy.CLIENT_LIST_URL))
        assertTrue(UrlPolicy.isAllowedHttpsUrl(UrlPolicy.BILL_PAYMENT_URL))
    }
}
