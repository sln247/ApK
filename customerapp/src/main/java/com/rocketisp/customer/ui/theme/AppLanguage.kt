package com.rocketisp.customer.ui.theme

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AppLanguage(val code: String, val shortLabel: String, val displayLabel: String) {
    ENGLISH("en", "EN", "English"),
    BENGALI("bn", "বাং", "বাংলা");

    companion object {
        fun fromCode(raw: String?): AppLanguage = when (raw?.trim()?.lowercase()) {
            "bn", "bengali", "bangla" -> BENGALI
            else -> ENGLISH
        }
    }
}

object AppLanguagePrefs {
    private const val PREFS_NAME = "rocket_care_ui_prefs"
    private const val KEY_LANGUAGE = "app_language_code"

    private val _languageFlow = MutableStateFlow(AppLanguage.ENGLISH)
    val languageFlow: StateFlow<AppLanguage> = _languageFlow.asStateFlow()

    @Volatile
    private var loaded = false

    fun getLanguage(context: Context): AppLanguage {
        if (!loaded) {
            synchronized(this) {
                if (!loaded) {
                    val saved = context.applicationContext
                        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .getString(KEY_LANGUAGE, AppLanguage.ENGLISH.code)
                    _languageFlow.value = AppLanguage.fromCode(saved)
                    loaded = true
                }
            }
        }
        return _languageFlow.value
    }

    fun setLanguage(context: Context, language: AppLanguage) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANGUAGE, language.code)
            .apply()
        loaded = true
        _languageFlow.value = language
    }

    fun resetForTest() {
        loaded = false
        _languageFlow.value = AppLanguage.ENGLISH
    }
}

@Immutable
data class RocketCareStrings(
    val language: AppLanguage,
    val appTitle: String,
    val brandTagline: String,
    val checkUpdates: String,
    val refreshAccount: String,
    val signOut: String,
    val languageToggleLabel: String,
    val languageSectionTitle: String,
    val languageSectionSubtitle: String,
    val englishOption: String,
    val bengaliOption: String,

    // Auth / Login
    val welcomeBack: String,
    val loginSubtitle: String,
    val subscriberIdLabel: String,
    val passwordLabel: String,
    val signInButton: String,
    val signingIn: String,
    val connectingCloud: String,
    val orDivider: String,
    val continueWithGoogle: String,
    val cloudConnectedPrefix: String,
    val connectedLabel: String,
    val switchAccount: String,
    val needHelpSupport: String,
    val usernameError: String,
    val passwordError: String,

    // Bottom Navigation Tabs
    val navHome: String,
    val navUsage: String,
    val navBillPay: String,
    val navSupport: String,
    val navProfile: String,

    // Overview / Dashboard
    val welcomeGreeting: String,
    val subscriberIdPrefix: String,
    val statusActive: String,
    val statusDue: String,
    val statusSuspended: String,
    val statusExpired: String,
    val statusUnknown: String,
    val statusOnline: String,
    val statusOffline: String,
    val internetConnected: String,
    val internetDisconnected: String,
    val packageLabel: String,
    val downloadLabel: String,
    val uploadLabel: String,
    val pingLabel: String,
    val quickActionsTitle: String,
    val actionPayBill: String,
    val actionUsageDiag: String,
    val actionPackageChange: String,
    val actionComplaints: String,
    val actionLiveChat: String,
    val actionShareScreen: String,
    val actionStopShare: String,
    val currentMonthBill: String,
    val monthlyTariff: String,
    val currentDue: String,
    val payNow: String,
    val viewHistory: String,
    val accountSummaryGuide: String,
    val verifiedBills: String,
    val pendingAdmin: String,
    val openTickets: String,
    val selfCareSteps: String,

    // Usage & Network Diagnostics
    val usageTitle: String,
    val connectionHealth: String,
    val liveTrafficTitle: String,
    val sessionDataLabel: String,
    val panelPingTitle: String,
    val serverPingTitle: String,
    val ispPingTitle: String,
    val devicePingTitle: String,
    val devicePingSubtitle: String,
    val networkDiagTitle: String,
    val runLiveTest: String,
    val reportIssue: String,
    val testingNetwork: String,
    val linkCapacity: String,
    val interfaceLabel: String,
    val dnsLabel: String,
    val packageExpiryInfo: String,
    val liveIpLabel: String,
    val uptimeLabel: String,
    val ispTrafficUnavailable: String,
    val unavailableLabel: String,
    val dataSourceLiveIsp: String,
    val dataSourceStale: String,
    val dataSourceDisconnected: String,
    val dataSourceUnknown: String,
    val dataSourceUnavailable: String,
    val peakDownloadLabel: String,
    val peakUploadLabel: String,
    val totalDownloadLabel: String,
    val totalUploadLabel: String,
    val lastUpdatedLabel: String,
    val ispGraphEmptyLabel: String,

    // Bill & Pay
    val payViaMfsTitle: String,
    val selectMethodPrompt: String,
    val sendMoneyNumberLabel: String,
    val submitTxnIdCta: String,
    val paymentHistoryTitle: String,
    val recordsSuffix: String,
    val allFilter: String,
    val noPaymentsTitle: String,
    val noPaymentsSubtitle: String,
    val waitingAdminVerify: String,
    val rejectedByAdminFallback: String,
    val editContact: String,

    // Support & Complaints
    val supportCenterTitle: String,
    val supportHeroQuote: String,
    val newTicketCta: String,
    val liveChatCta: String,
    val shareScreenCta: String,
    val stopShareCta: String,
    val quickSelfCheckTitle: String,
    val quickSelfCheckSteps: String,
    val yourTicketsTitle: String,
    val ticketsSuffix: String,
    val noTicketsTitle: String,
    val noTicketsSubtitle: String,
    val remoteShareActiveTitle: String,
    val remoteShareRequestedTitle: String,
    val remoteShareActiveBody: String,
    val remoteShareRequestedBody: String,
    val allowAndShare: String,
    val decline: String,
    val stopSharing: String,

    // Profile
    val profileTitle: String,
    val accountDetailsTitle: String,
    val customerNameLabel: String,
    val phoneNumberLabel: String,
    val zoneAreaLabel: String,
    val connectionTypeLabel: String,
    val appVersionLabel: String,
    val checkAppUpdateRow: String,
    val signOutAccount: String,

    // Common Dialogs & Actions
    val saveLabel: String,
    val cancelLabel: String,
    val closeLabel: String,
    val copyLabel: String,
    val shareLabel: String,
    val deleteLabel: String,
    val retryLabel: String,
    val markResolved: String,
    val updateAvailableTitle: String,
    val updateRequiredBadge: String,
    val updateOptionalBadge: String,
    val updateNowCta: String,
    val updateLaterCta: String,
    val installUpdateCta: String,
    val allowAppInstallsCta: String
)

val EnglishStrings = RocketCareStrings(
    language = AppLanguage.ENGLISH,
    appTitle = "Rocket Care",
    brandTagline = "Stay Connected, Always With You",
    checkUpdates = "Check for App Updates",
    refreshAccount = "Refresh Account",
    signOut = "Sign Out",
    languageToggleLabel = "EN",
    languageSectionTitle = "App Language / ভাষা",
    languageSectionSubtitle = "Switch between English and বাংলা anytime",
    englishOption = "English",
    bengaliOption = "বাংলা (Bengali)",

    welcomeBack = "Welcome Back",
    loginSubtitle = "Sign in with your PPPoE username and password to manage your connection, bills, and support.",
    subscriberIdLabel = "Customer ID / PPPoE Username",
    passwordLabel = "Password",
    signInButton = "Sign In",
    signingIn = "Signing in…",
    connectingCloud = "Connecting Firebase Auth…",
    orDivider = "OR",
    continueWithGoogle = "Continue with Google",
    cloudConnectedPrefix = "Firebase Auth: %s",
    connectedLabel = "Connected",
    switchAccount = "Switch",
    needHelpSupport = "Check Connection / Contact ISP",
    usernameError = "Enter a valid username (2–40 characters).",
    passwordError = "Enter your password (at least 4 characters).",

    navHome = "Home",
    navUsage = "Usage",
    navBillPay = "Billing",
    navSupport = "Support",
    navProfile = "Profile",

    welcomeGreeting = "Welcome,",
    subscriberIdPrefix = "Subscriber ID",
    statusActive = "Active",
    statusDue = "Due",
    statusSuspended = "Suspended",
    statusExpired = "Expired",
    statusUnknown = "Unknown",
    statusOnline = "Online",
    statusOffline = "Offline",
    internetConnected = "Internet Connected",
    internetDisconnected = "Connection Offline",
    packageLabel = "Package",
    downloadLabel = "Download",
    uploadLabel = "Upload",
    pingLabel = "Ping",
    quickActionsTitle = "Quick Services",
    actionPayBill = "Pay & Verify Bill",
    actionUsageDiag = "Usage & Ping",
    actionPackageChange = "Package Change",
    actionComplaints = "Complaints",
    actionLiveChat = "Live Chat",
    actionShareScreen = "Share Screen",
    actionStopShare = "Stop Share",
    currentMonthBill = "Current Month Bill",
    monthlyTariff = "Monthly Tariff",
    currentDue = "Current Due",
    payNow = "Pay Now",
    viewHistory = "History",
    accountSummaryGuide = "Account Activity & Self-Care Guide",
    verifiedBills = "Verified",
    pendingAdmin = "Pending",
    openTickets = "Open Tickets",
    selfCareSteps = "• Send Money via bKash, Nagad, or Rocket and submit your TxnID + Account Number in Billing.\n• Once Admin verifies your TxnID, your Due Balance clears automatically.",

    usageTitle = "Internet Usage & Diagnostics",
    connectionHealth = "Live Connection Health",
    liveTrafficTitle = "ISP Live Traffic",
    sessionDataLabel = "Session Total",
    panelPingTitle = "ISP Ping (Panel)",
    serverPingTitle = "Device Ping (Phone)",
    ispPingTitle = "ISP Ping (Panel)",
    devicePingTitle = "Device Ping (Phone)",
    devicePingSubtitle = "Phone check only (separate from ISP Ping)",
    networkDiagTitle = "Network Diagnostic",
    runLiveTest = "Run Live Test",
    reportIssue = "Report Issue",
    testingNetwork = "Testing phone connectivity & Device Ping RTT…",
    linkCapacity = "Link Capacity",
    interfaceLabel = "Interface",
    dnsLabel = "DNS Servers",
    packageExpiryInfo = "Plan & Session Details",
    liveIpLabel = "Live IP",
    uptimeLabel = "Uptime",
    ispTrafficUnavailable = "ISP Traffic Unavailable",
    unavailableLabel = "Unavailable",
    dataSourceLiveIsp = "Live ISP Panel",
    dataSourceStale = "Stale Data",
    dataSourceDisconnected = "PPPoE Disconnected",
    dataSourceUnknown = "Status Unknown",
    dataSourceUnavailable = "ISP Panel Unavailable",
    peakDownloadLabel = "Peak Download",
    peakUploadLabel = "Peak Upload",
    totalDownloadLabel = "Total Download",
    totalUploadLabel = "Total Upload",
    lastUpdatedLabel = "Updated",
    ispGraphEmptyLabel = "No real ISP traffic samples captured from panel yet.",

    payViaMfsTitle = "Select Payment Method",
    selectMethodPrompt = "Send Money to our ISP wallet, then submit your TxnID",
    sendMoneyNumberLabel = "Send Money No.",
    submitTxnIdCta = "Submit TxnID",
    paymentHistoryTitle = "Payment & TxnID History",
    recordsSuffix = "records",
    allFilter = "All",
    noPaymentsTitle = "No Payments Submitted Yet",
    noPaymentsSubtitle = "Send Money via bKash, Nagad, or Rocket and submit your TxnID & Sender Account Number for instant verification.",
    waitingAdminVerify = "Waiting for ISP Admin TxnID verification to clear your Due Balance.",
    rejectedByAdminFallback = "Rejected by Admin. Tap to remove or re-submit with valid TxnID.",
    editContact = "Edit Contact",

    supportCenterTitle = "Support Center",
    supportHeroQuote = "We are always here by your side for fast broadband help.",
    newTicketCta = "Submit New Ticket",
    liveChatCta = "Live Chat",
    shareScreenCta = "Share Screen",
    stopShareCta = "Stop Share",
    quickSelfCheckTitle = "Quick Connection Self-Check",
    quickSelfCheckSteps = "1. Check if ONU shows a blinking red LOS light (fiber cut).\n2. Restart router & ONU for 30 seconds.\n3. Verify due bill is cleared in Billing.",
    yourTicketsTitle = "Your Support Tickets",
    ticketsSuffix = "tickets",
    noTicketsTitle = "No Support Tickets Yet",
    noTicketsSubtitle = "Report slow speed, LOS red light, PPPoE disconnection, package upgrades, or TxnID questions directly to Rocket ISP Admin.",
    remoteShareActiveTitle = "Remote Screen Share Active",
    remoteShareRequestedTitle = "Admin Requested Remote Screen Share",
    remoteShareActiveBody = "Live view is visible to Rocket ISP Admin. Tap Stop anytime.",
    remoteShareRequestedBody = "Allow ISP Support Admin to view your device screen for remote help.",
    allowAndShare = "Allow & Share",
    decline = "Decline",
    stopSharing = "Stop Screen Sharing",

    profileTitle = "My Profile & Settings",
    accountDetailsTitle = "Subscriber Information",
    customerNameLabel = "Customer Name",
    phoneNumberLabel = "Phone Number",
    zoneAreaLabel = "Zone / Box",
    connectionTypeLabel = "Connection Type",
    appVersionLabel = "App Version",
    checkAppUpdateRow = "Check for App Update",
    signOutAccount = "Sign Out from Rocket Care",

    saveLabel = "Save",
    cancelLabel = "Cancel",
    closeLabel = "Close",
    copyLabel = "Copy",
    shareLabel = "Share",
    deleteLabel = "Delete",
    retryLabel = "Retry",
    markResolved = "Mark Resolved",
    updateAvailableTitle = "Rocket Care Update Available",
    updateRequiredBadge = "Required Update",
    updateOptionalBadge = "New Release",
    updateNowCta = "Update Now",
    updateLaterCta = "Later",
    installUpdateCta = "Install Update",
    allowAppInstallsCta = "Allow App Installs"
)

val BengaliStrings = RocketCareStrings(
    language = AppLanguage.BENGALI,
    appTitle = "Rocket Care",
    brandTagline = "সবসময় সংযুক্ত, সর্বদা আপনার সাথে",
    checkUpdates = "অ্যাপ আপডেট যাচাই করুন",
    refreshAccount = "অ্যাকাউন্ট রিফ্রেশ করুন",
    signOut = "লগ আউট",
    languageToggleLabel = "বাংলা",
    languageSectionTitle = "অ্যাপের ভাষা (Language)",
    languageSectionSubtitle = "যেকোনো সময় ইংরেজি ও বাংলা পরিবর্তন করুন",
    englishOption = "English",
    bengaliOption = "বাংলা",

    welcomeBack = "স্বাগতম ফিরে",
    loginSubtitle = "আপনার কানেকশন, বিল পরিশোধ ও সাপোর্ট দেখতে আপনার PPPoE ইউজারনেম ও পাসওয়ার্ড দিয়ে লগইন করুন।",
    subscriberIdLabel = "গ্রাহক আইডি / ইউজারনেম",
    passwordLabel = "পাসওয়ার্ড",
    signInButton = "লগইন করুন",
    signingIn = "লগইন হচ্ছে…",
    connectingCloud = "ক্লাউড কানেক্ট হচ্ছে…",
    orDivider = "অথবা",
    continueWithGoogle = "Google দিয়ে চালিয়ে যান",
    cloudConnectedPrefix = "ক্লাউড অ্যাকাউন্ট: %s",
    connectedLabel = "সংযুক্ত",
    switchAccount = "পরিবর্তন",
    needHelpSupport = "কানেকশন / সাপোর্ট যাচাই",
    usernameError = "সঠিক ইউজারনেম লিখুন (২–৪০ অক্ষর)।",
    passwordError = "সঠিক পাসওয়ার্ড লিখুন (কমপক্ষে ৪ অক্ষর)।",

    navHome = "হোম",
    navUsage = "ব্যবহার",
    navBillPay = "বিল পে",
    navSupport = "সাপোর্ট",
    navProfile = "প্রোফাইল",

    welcomeGreeting = "স্বাগতম,",
    subscriberIdPrefix = "গ্রাহক নং",
    statusActive = "সক্রিয়",
    statusDue = "বকেয়া",
    statusSuspended = "স্থগিত",
    statusExpired = "মেয়াদোত্তীর্ণ",
    statusUnknown = "অজানা",
    statusOnline = "অনলাইন",
    statusOffline = "অফলাইন",
    internetConnected = "ইন্টারনেট সংযুক্ত",
    internetDisconnected = "সংযোগ বিচ্ছিন্ন",
    packageLabel = "প্যাকেজ",
    downloadLabel = "ডাউনলোড",
    uploadLabel = "আপলোড",
    pingLabel = "পিং (Ping)",
    quickActionsTitle = "দ্রুত সেবা সমূহ",
    actionPayBill = "বিল পরিশোধ",
    actionUsageDiag = "ব্যবহার ও স্পিড",
    actionPackageChange = "প্যাকেজ পরিবর্তন",
    actionComplaints = "অভিযোগ করুন",
    actionLiveChat = "লাইভ চ্যাট",
    actionShareScreen = "স্ক্রিন শেয়ার",
    actionStopShare = "শেয়ার বন্ধ",
    currentMonthBill = "চলতি মাসের বিল",
    monthlyTariff = "মাসিক বিল",
    currentDue = "মোট বকেয়া",
    payNow = "পরিশোধ করুন",
    viewHistory = "হিস্ট্রি দেখুন",
    accountSummaryGuide = "অ্যাকাউন্ট তথ্য ও সেলফ-কেয়ার গাইড",
    verifiedBills = "ভেরিফাইড",
    pendingAdmin = "অপেক্ষমাণ",
    openTickets = "চলমান অভিযোগ",
    selfCareSteps = "• বিকাশ, নগদ বা রকেটের মাধ্যমে Send Money করে TxnID এবং প্রেরক নম্বর জমা দিন।\n• অ্যাডমিন যাচাই করার সাথে সাথে আপনার বকেয়া বিল স্বয়ংক্রিয়ভাবে পরিশোধ হয়ে যাবে।",

    usageTitle = "ইন্টারনেট ব্যবহার ও ডায়াগনস্টিক",
    connectionHealth = "লাইভ সংযোগের অবস্থা",
    liveTrafficTitle = "ISP লাইভ ট্রাফিক",
    sessionDataLabel = "সেশন ডেটা",
    panelPingTitle = "ISP পিং (প্যানেল)",
    serverPingTitle = "ডিভাইস পিং (ফোন)",
    ispPingTitle = "ISP পিং (প্যানেল)",
    devicePingTitle = "ডিভাইস পিং (ফোন)",
    devicePingSubtitle = "শুধুমাত্র ফোনের কানেকশন যাচাই (ISP পিং নয়)",
    networkDiagTitle = "নেটওয়ার্ক ডায়াগনস্টিক",
    runLiveTest = "লাইভ টেস্ট করুন",
    reportIssue = "অভিযোগ পাঠান",
    testingNetwork = "ফোনের নেটওয়ার্ক ও ডিভাইস পিং পরীক্ষা হচ্ছে…",
    linkCapacity = "লিংক সক্ষমতা",
    interfaceLabel = "ইন্টারফেস",
    dnsLabel = "ডিএনএস (DNS)",
    packageExpiryInfo = "প্যাকেজ ও সেশন তথ্য",
    liveIpLabel = "লাইভ আইপি",
    uptimeLabel = "আপটাইম",
    ispTrafficUnavailable = "ISP ট্রাফিক পাওয়া যাচ্ছে না",
    unavailableLabel = "পাওয়া যায়নি",
    dataSourceLiveIsp = "লাইভ ISP প্যানেল",
    dataSourceStale = "পুরোনো তথ্য",
    dataSourceDisconnected = "PPPoE সংযোগ বিচ্ছিন্ন",
    dataSourceUnknown = "স্ট্যাটাস অজানা",
    dataSourceUnavailable = "ISP প্যানেল ডেটা নেই",
    peakDownloadLabel = "সর্বোচ্চ ডাউনলোড",
    peakUploadLabel = "সর্বোচ্চ আপলোড",
    totalDownloadLabel = "মোট ডাউনলোড",
    totalUploadLabel = "মোট আপলোড",
    lastUpdatedLabel = "আপডেট",
    ispGraphEmptyLabel = "প্যানেল থেকে এখনো প্রকৃত ISP ট্রাফিক গ্রাফ পাওয়া যায়নি।",

    payViaMfsTitle = "পেমেন্ট পদ্ধতি নির্বাচন করুন",
    selectMethodPrompt = "আমাদের নম্বরে Send Money করে নিচে TxnID জমা দিন",
    sendMoneyNumberLabel = "সেন্ড মানি নম্বর",
    submitTxnIdCta = "TxnID জমা দিন",
    paymentHistoryTitle = "পূর্ববর্তী পরিশোধের ইতিহাস",
    recordsSuffix = "টি তথ্য",
    allFilter = "সবগুলো",
    noPaymentsTitle = "এখনও কোনো পেমেন্ট জমা হয়নি",
    noPaymentsSubtitle = "বিকাশ, নগদ বা রকেটে টাকা পাঠিয়ে TxnID ও প্রেরক নম্বর জমা দিন। অ্যাডমিন যাচাই করলে বকেয়া পরিশোধ হবে।",
    waitingAdminVerify = "অ্যাডমিন আপনার TxnID যাচাই করার অপেক্ষায় আছে।",
    rejectedByAdminFallback = "অ্যাডমিন বাতিল করেছেন। সঠিক TxnID দিয়ে আবার জমা দিন।",
    editContact = "তথ্য সংশোধন",

    supportCenterTitle = "সাপোর্ট সেন্টার",
    supportHeroQuote = "দ্রুত ইন্টারনেট সেবার জন্য আমরা সবসময় আপনার পাশে আছি।",
    newTicketCta = "নতুন অভিযোগ জমা দিন",
    liveChatCta = "লাইভ চ্যাট",
    shareScreenCta = "স্ক্রিন শেয়ার",
    stopShareCta = "শেয়ার বন্ধ",
    quickSelfCheckTitle = "দ্রুত সংযোগ পরীক্ষা গাইড",
    quickSelfCheckSteps = "১. রাউটার/ONU-তে লাল LOS লাইট জ্বলছে কি না দেখুন।\n২. রাউটার ও ONU ৩০ সেকেন্ড বন্ধ করে আবার চালু করুন।\n৩. বিল পে সেকশনে আপনার বকেয়া পরিশোধ হয়েছে কি না দেখুন।",
    yourTicketsTitle = "আপনার অভিযোগ সমূহ",
    ticketsSuffix = "টি টিকেট",
    noTicketsTitle = "কোনো অভিযোগ জমা নেই",
    noTicketsSubtitle = "কম স্পিড, লাল বাতি (LOS), সংযোগ বিচ্ছিন্ন, প্যাকেজ পরিবর্তন বা পেমেন্ট সংক্রান্ত যেকোনো সমস্যা এখানে জানান।",
    remoteShareActiveTitle = "রিমোট স্ক্রিন শেয়ার চালু আছে",
    remoteShareRequestedTitle = "অ্যাডমিন স্ক্রিন শেয়ারের অনুরোধ করেছেন",
    remoteShareActiveBody = "আইএসপি সাপোর্ট টিম আপনার স্ক্রিন দেখতে পাচ্ছেন। যেকোনো সময় বন্ধ করতে পারেন।",
    remoteShareRequestedBody = "সাপোর্ট টিমকে সমস্যা সমাধানের জন্য আপনার স্ক্রিন দেখার অনুমতি দিন।",
    allowAndShare = "অনুমতি দিন ও শেয়ার করুন",
    decline = "বাতিল",
    stopSharing = "স্ক্রিন শেয়ার বন্ধ করুন",

    profileTitle = "আমার প্রোফাইল ও সেটিংস",
    accountDetailsTitle = "গ্রাহকের তথ্য",
    customerNameLabel = "গ্রাহকের নাম",
    phoneNumberLabel = "মোবাইল নম্বর",
    zoneAreaLabel = "জোন / বক্স",
    connectionTypeLabel = "সংযোগের ধরন",
    appVersionLabel = "অ্যাপ ভার্সন",
    checkAppUpdateRow = "অ্যাপ আপডেট যাচাই করুন",
    signOutAccount = "Rocket Care থেকে লগ আউট",

    saveLabel = "সংরক্ষণ",
    cancelLabel = "বাতিল",
    closeLabel = "বন্ধ করুন",
    copyLabel = "কপি",
    shareLabel = "শেয়ার",
    deleteLabel = "মুছুন",
    retryLabel = "আবার চেষ্টা",
    markResolved = "সমাধান হয়েছে",
    updateAvailableTitle = "Rocket Care নতুন আপডেট উপলব্ধ",
    updateRequiredBadge = "জরুরি আপডেট",
    updateOptionalBadge = "নতুন ভার্সন",
    updateNowCta = "আপডেট করুন",
    updateLaterCta = "পরে",
    installUpdateCta = "ইন্সটল করুন",
    allowAppInstallsCta = "ইন্সটল অনুমতি দিন"
)

fun stringsForLanguage(language: AppLanguage): RocketCareStrings = when (language) {
    AppLanguage.ENGLISH -> EnglishStrings
    AppLanguage.BENGALI -> BengaliStrings
}

val LocalAppLanguage = staticCompositionLocalOf { AppLanguage.ENGLISH }
val LocalAppStrings = staticCompositionLocalOf { EnglishStrings }
val LocalSetAppLanguage = staticCompositionLocalOf<(AppLanguage) -> Unit> { {} }
