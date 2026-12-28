package com.wangzan101.mika.settings.ui.models

import com.wangzan101.mika.R
import com.wangzan101.mika.core.model.chatgpt.ChatGptAuth
import com.wangzan101.mika.core.model.oauth.OpenRouterAuth
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.voice.SystemSpeech
import com.wangzan101.mika.settings.ChatGptSignIns
import com.wangzan101.mika.i18n.tr
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.core.model.ModelRole
import com.wangzan101.mika.settings.ModelContextSettings
import com.wangzan101.mika.settings.DecisionSettings
import com.wangzan101.mika.settings.ModelOption
import com.wangzan101.mika.settings.ModelOptions
import com.wangzan101.mika.settings.ProviderConfig
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.VoiceChoice
import com.wangzan101.mika.voice.model.VoiceCatalogSnapshot
import com.wangzan101.mika.settings.VoiceSettings
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.RowValue
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.PageBackground
import com.wangzan101.mika.ui.components.PageIntro
import com.wangzan101.mika.ui.components.ProgressDots
import com.wangzan101.mika.ui.components.TopBar
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import com.wangzan101.mika.settings.ui.JevSettingsScreen
import com.wangzan101.mika.settings.ui.UsageCopy
import com.wangzan101.mika.setup.ui.Onboarding
import com.wangzan101.mika.setup.ui.OnboardingStep
import com.wangzan101.mika.ui.NavSlide
import com.wangzan101.mika.ui.rememberPageStates
import com.wangzan101.mika.ui.Route
import com.wangzan101.mika.ui.openInBrowser
import com.wangzan101.mika.voice.ui.VoiceHubSection
import com.wangzan101.mika.voice.ui.voiceState

/**
 * Model setup: two blocks, roles (main model, vision model, light model) and providers. During first-time onboarding [onboarding] is true
 * (providers come first and the bottom has progress dots and "Next"); Settings › Models ([ModelsScreen]) is this same page with a different title and lead text and no bottom button.
 * Choosing a purpose, provider details, and all of a provider's models are sub-pages of this page. During onboarding, "Next" is only enabled once the main model is chosen; tapping it calls [onDone];
 * "Later" is always tappable and also calls [onDone]; the app can be entered even with no model configured.
 */
@Composable
fun ModelSetupScreen(
    store: ProviderStore, onboarding: Boolean, onBack: () -> Unit, onDone: () -> Unit,
    /** In settings, the "Speech to text" card opens the picker; the onboarding flow does not pass it, so the card does not appear. */
    onOpenSpeech: (() -> Unit)? = null,
    /** In settings, the "Voice model" card opens its settings page; the onboarding flow does not pass it, so the card does not appear. */
    onOpenVoice: (() -> Unit)? = null,
    /** In settings, the "Image model" card opens its settings page; the onboarding flow does not pass it, so the card does not appear. */
    onOpenImage: (() -> Unit)? = null,
    /** In settings, tapping the "Video model" card opens its settings page; the onboarding flow does not pass it, so the card does not appear. */
    onOpenVideo: (() -> Unit)? = null,
    /** View Token usage in settings; the onboarding flow does not pass it. */
    onOpenUsage: (() -> Unit)? = null,
    /** In settings, open the unified voice model catalog; the onboarding flow does not pass it. */
    onOpenVoiceCatalog: (() -> Unit)? = null,
    /** In settings, open the "Voice call" picker; the onboarding flow does not pass it. */
    onOpenCallMode: (() -> Unit)? = null,
    /** Opens "Web search"; when null the models page hides this row (onboarding flow). */
    onOpenWebSearch: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val vm = remember {
        val signIns = (context.applicationContext as? MikaApp)?.chatGptSignIn ?: ChatGptSignIns(scope)
        val voiceModels = com.wangzan101.mika.voice.model.VoiceModelEnvironment.get(context.applicationContext)
        val voiceAccounts = voiceModels.credentialStore?.let {
            com.wangzan101.mika.voice.model.VoiceAccountManager(voiceModels.catalog, it)
        }
        ModelSetupViewModel(
            store, scope, browser = AndroidSignInBrowser(context.applicationContext), signIns = signIns,
            speech = (context.applicationContext as? MikaApp)?.speech,
            systemSpeech = {
                val silent = (context.applicationContext as? MikaApp)?.speech?.systemSilent?.value ?: false
                SystemSpeech.capability(context.applicationContext, silent)
            },
            voiceAccounts = voiceAccounts,
        )
    }
    val ui by vm.state.collectAsState()
    val voiceSettings = if (onOpenVoice != null) (context.applicationContext as? VoiceSettings.Owner)?.voiceSettings else null
    val voiceState = voiceSettings?.state?.collectAsState()?.value
    val voiceChoice = voiceState?.choice
    // Read-aloud/call choices changed on a sub-page must be visible here immediately, so follow the catalog directly instead of waiting for the vm's next sync
    val liveVoiceCatalog = if (onOpenCallMode != null) {
        remember { com.wangzan101.mika.voice.model.VoiceModelEnvironment.get(context) }.catalog.state.collectAsState().value
    } else null
    var picking by rememberSaveable { mutableStateOf<ModelRole?>(null) }
    var pickingFallbackRole by rememberSaveable { mutableStateOf<ModelRole?>(null) }
    var pickingFallbackSlot by rememberSaveable { mutableStateOf<Int?>(null) }
    var groupsOpen by rememberSaveable { mutableStateOf(false) }
    // "" means creating a new group, null means not editing a group
    var groupEditing by rememberSaveable { mutableStateOf<String?>(null) }
    var openProvider by rememberSaveable { mutableStateOf<String?>(null) }
    var allModels by rememberSaveable { mutableStateOf(false) }
    var openDecision by rememberSaveable { mutableStateOf(false) }
    var fallbacksOpen by rememberSaveable { mutableStateOf(false) }
    var showProviders by rememberSaveable { mutableStateOf(false) }
    // Which filter the expanded "Add provider" catalog on the "Providers" page uses; set when entering from another page with a purpose
    var providersFilter by rememberSaveable { mutableStateOf<VendorFilter?>(null) }
    var formOnly by rememberSaveable { mutableStateOf<List<String>?>(null) }
    // Open the key entry page limited to these presets (several endpoints of one vendor; two local models; one custom), preselecting [preset]
    fun openKeyForm(presets: List<String>, preset: String) {
        formOnly = presets
        vm.selectPreset(preset)
        vm.openForm()
    }
    // "Sign in with account": a small panel opened at the bottom of the catalog, listing three vendors
    var accountsSheet by rememberSaveable { mutableStateOf(false) }
    // Another page (image, video) asks to open the catalog with a filter: go straight to the catalog on the providers page
    val requested by VendorDirectoryRequest.pending.collectAsState()
    LaunchedEffect(requested) {
        val ask = requested ?: return@LaunchedEffect
        VendorDirectoryRequest.pending.value = null
        if (onOpenImage == null) return@LaunchedEffect
        showProviders = true
        val v = com.wangzan101.mika.settings.Vendors.byId(ask.vendor)
        if (v != null && v.presets.isNotEmpty()) {
            providersFilter = null
            openKeyForm(v.presets, v.presets.first())
        } else {
            providersFilter = VendorFilter.of(ask.ability)
        }
    }
    // Added successfully from the catalog on the providers page (one more provider): the providers page opened from a picker/onboarding collapses back to the previous page;
    // Entered from settings stays on the providers page to see the newly added one
    var providerCount by remember { mutableStateOf(ui.providers.size) }
    LaunchedEffect(ui.providers.size, ui.formOpen) {
        // After saving on the key entry page it stays open to show the result, so don't collapse then (collapse after tapping "Done")
        if (!ui.formOpen) {
            if (ui.providers.size > providerCount && showProviders &&
                (onboarding || picking != null || pickingFallbackSlot != null)
            ) {
                showProviders = false
                providersFilter = null
            }
            providerCount = ui.providers.size
        }
    }
    // When the form closes (saved or back), forget the "only this vendor" restriction
    var formWasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(ui.formOpen) { if (formWasOpen && !ui.formOpen) formOnly = null; formWasOpen = ui.formOpen }
    val searchSettings = remember { if (onOpenWebSearch != null) com.wangzan101.mika.settings.WebSearchSettings.get(context) else null }
    // While "Advanced settings" is open, returning from pages opened inside it lands back on it
    var advancedOpen by rememberSaveable { mutableStateOf(false) }
    // Account sign-in panel: it can be opened from both the add form and provider details, and closing it mid sign-in does not interrupt the sign-in
    var signInSheet by rememberSaveable { mutableStateOf<SignInKind?>(null) }

    // Account sign-in succeeded: close the panel and open this provider's details (see the account and models, set the main model)
    LaunchedEffect(ui.signedInProvider) {
        val id = ui.signedInProvider ?: return@LaunchedEffect
        signInSheet = null
        if (picking == null && pickingFallbackSlot == null) {
            openProvider = id
            allModels = false
            showProviders = false
            providersFilter = null
        } else if (showProviders) {
            showProviders = false
            providersFilter = null
        }
        vm.signedInShown()
    }
    // A successful ChatGPT sign-in stays on this page as before (the first time it explains that plan quota is used) and the panel closes
    LaunchedEffect(ui.chatGptAccount?.signedIn, ui.chatGptSignIn) {
        if (signInSheet == SignInKind.ChatGpt && ui.chatGptAccount?.signedIn == true && ui.chatGptSignIn == ListState.Idle) signInSheet = null
    }

    val provider = openProvider?.let { id -> ui.providers.firstOrNull { it.id == id } }
    val role = picking
    // Where clicking a vendor in the directory goes: already connected opens details; with chat presets goes to the Key entry page (directory stays, back returns to it);
    // voice-only goes to voice accounts, search-only goes to web search, video-only (Kling) goes to the video page
    val directoryActions = VendorDirectoryActions(
        pick = { v ->
            val connected = ui.providers.firstOrNull { com.wangzan101.mika.settings.Vendors.of(it) == v }
            when {
                connected != null -> { openProvider = connected.id; allModels = false }
                v.presets.isNotEmpty() -> openKeyForm(v.presets, v.presets.first())
                v.voice != null -> onOpenVoiceCatalog?.invoke()
                v.search != null -> onOpenWebSearch?.invoke()
                else -> { VideoVendorRequest.pending.value = v.id; onOpenVideo?.invoke() }
            }
        },
        signIn = { accountsSheet = true },
        local = { openKeyForm(LOCAL_PRESETS, LOCAL_PRESETS.first()) },
        custom = { com.wangzan101.mika.settings.ProviderPresets.custom.label.let { openKeyForm(listOf(it), it) } },
    )
    val actions = ModelSetupActions(
        selectPreset = vm::selectPreset, setKind = vm::setKind, setBaseUrl = vm::setBaseUrl, setAccountId = vm::setAccountId, setApiKey = vm::setApiKey,
        setModel = vm::setModel, setManual = vm::setManual, setName = vm::setName, setNickname = vm::setNickname,
        testAndSave = vm::testAndSave,
        saveUntested = vm::saveWithoutTest,
        openForm = vm::openForm, closeForm = vm::closeForm,
        // Keep showProviders when opening details from the providers page, so Back returns to the providers page and not the model page
        openProvider = {
            if (ui.formOpen) vm.closeForm()
            openProvider = it
            allModels = false
        }, pickRole = { picking = it },
        openDirectory = { providersFilter = it; showProviders = true },
        directory = directoryActions.takeIf { onboarding },
        pickFallback = { pickingFallbackRole = ModelRole.Main; pickingFallbackSlot = it },
        pickRoleFallback = { r, s -> pickingFallbackRole = r; pickingFallbackSlot = s },
        clearFallback = vm::clearFallback,
        moveFallback = vm::moveFallback,
        openProviders = { providersFilter = null; showProviders = true },
        openGroups = { groupsOpen = true },
        openFallbacks = { fallbacksOpen = true },
        next = onDone, openSpeech = onOpenSpeech,
        openVoice = onOpenVoice, openImage = onOpenImage, openVideo = onOpenVideo, openUsage = onOpenUsage,
        openVoiceCatalog = onOpenVoiceCatalog, openCallMode = onOpenCallMode,
        openDecision = { openDecision = true }, openSignIn = { signInSheet = it },
        openAdvanced = { advancedOpen = true }, openWebSearch = onOpenWebSearch,
        setReasoningEffort = vm::setReasoningEffort, setModelContext = vm::setModelContext,
    )
    // Internal sub-pages: stable identity (data changes do not replay the animation) and a depth level (which decides the slide direction)
    // The provider page and details stack on top of the page that opened them, one level deeper
    val base: ModelSubPage = when {
        pickingFallbackSlot != null -> ModelSubPage.FallbackPick(pickingFallbackRole ?: ModelRole.Main, pickingFallbackSlot!!, fallbacksOpen)
        fallbacksOpen -> ModelSubPage.Fallbacks
        role != null -> ModelSubPage.RolePick(role)
        advancedOpen -> ModelSubPage.Advanced
        else -> ModelSubPage.Main
    }
    val under: ModelSubPage = if (showProviders) ModelSubPage.Providers(base.depth + 1) else base
    val origin: ModelSubPage = when {
        openDecision -> ModelSubPage.Decision
        groupEditing != null -> ModelSubPage.GroupEdit(groupEditing ?: "")
        groupsOpen -> ModelSubPage.Groups
        provider != null && allModels -> ModelSubPage.AllModels(provider.id, under.depth + 2)
        provider != null -> ModelSubPage.Detail(provider.id, under.depth + 1)
        else -> under
    }
    // "Which presets only" travels with the page: cleared when the form closes, and the sliding-out page finishes drawing with its own
    val subPage = if (ui.formOpen) ModelSubPage.AddProvider(origin.depth + 1, formOnly) else origin
    // The old page still renders during the page-change animation: when a provider was just deleted, the details page can still draw from cached data and then exit
    var heldProviders by remember { mutableStateOf(ui.providers) }
    if (ui.providers.isNotEmpty()) heldProviders = ui.providers
    // Same for the Key entry page: the form clears immediately on back, the sliding-out frames use the last state before closing, no other form flashes
    var heldUi by remember { mutableStateOf(ui) }
    if (ui.formOpen) heldUi = ui
    // Scroll positions and so on for subpages: restored as-is when returning to the parent, and dropped when a subpage exits (rules in PageStates)
    val pageStates = rememberPageStates()
    NavSlide(subPage, depth = { it.depth }, states = pageStates) { page ->
    when (page) {
        is ModelSubPage.AddProvider -> {
            val shown = if (ui.formOpen) ui else heldUi
            // Close after saving and viewing the result: when entered from the picker/onboarding, the provider page closes too, returning to the original page
            val close = {
                if (ui.saved != null && showProviders && (onboarding || picking != null || pickingFallbackSlot != null)) {
                    showProviders = false
                    providersFilter = null
                }
                vm.closeForm()
            }
            BackHandler(onBack = close)
            // Title shows this vendor; local models and custom endpoints use the name from that directory row
            val presets = page.only ?: listOf(shown.form.preset)
            val vendor = com.wangzan101.mika.settings.Vendors.byPreset(presets.first())
            val title = when {
                vendor != null -> vendor.name
                presets.all { AddForm.presetFor(it).selfHosted } -> stringResource(R.string.vendor_local)
                presets == listOf(com.wangzan101.mika.settings.ProviderPresets.custom.label) -> stringResource(R.string.vendor_custom)
                else -> ModelsCopy.ADD_PROVIDER
            }
            Page(title, onBack = close) {
                VendorKeyForm(shown, actions, presets, vendor, VendorFormActions(
                    useCustomUrl = vm::useCustomUrl, testAndSave = { vm.testAndSave(stay = true) }, done = close,
                ))
            }
        }
        is ModelSubPage.Decision -> JevSettingsScreen(remember { DecisionSettings.get(context) }, onBack = { openDecision = false })
        is ModelSubPage.Detail, is ModelSubPage.AllModels -> {
            val pid = if (page is ModelSubPage.Detail) page.id else (page as ModelSubPage.AllModels).id
            val p = ui.providers.firstOrNull { it.id == pid } ?: heldProviders.firstOrNull { it.id == pid }
            if (p != null) {
                LaunchedEffect(p.id) { vm.ensureListed() }
                val accountKind = when {
                    p.kind == ProviderConfig.Kind.Xai -> SignInKind.Xai
                    p.kind == ProviderConfig.Kind.OpenCodeGo -> SignInKind.OpenCodeGo
                    p.signIn == ProviderStore.OPENROUTER_SIGN_IN -> SignInKind.OpenRouter
                    else -> null
                }
                val detailActions = ProviderDetailActions(
                    refresh = { vm.refresh(p.id) }, changeKey = { vm.changeKey(p.id, it) },
                    addKey = { vm.addProviderKey(p.id, it) },
                    removeKey = { vm.removeProviderKey(p.id, it) },
                    reactivateKeys = { vm.reactivateProviderKeys(p.id) },
                    remove = { vm.removeProvider(p.id); openProvider = null; allModels = false },
                    use = { r, model, done -> vm.useFromProvider(r, p.id, model, done) },
                    clearPick = vm::clearManualPick,
                    setVision = { model, sees -> vm.setModelVision(p.id, model, sees) },
                    setServiceTier = { model, tier -> vm.setModelServiceTier(p.id, model, tier) },
                    showAll = { allModels = true },
                    retestModel = { model -> vm.retestModel(p.id, model) },
                    voiceUsage = vm::providerVoiceUsage,
                    // ChatGPT still signs in through the browser directly; xAI, OpenCode Go and OpenRouter open the explanation panel first
                    signIn = { if (accountKind != null) signInSheet = accountKind else vm.signInWithChatGpt() },
                    signOut = { if (accountKind != null) vm.signOutAccount(p.id) else vm.signOutChatGpt(p.id) },
                    manageUsage = {
                        openInBrowser(context, when (accountKind) {
                            SignInKind.Xai -> ModelsCopy.ACCOUNT_MANAGE_URL
                            SignInKind.OpenCodeGo -> ModelsCopy.OPENCODE_MANAGE_URL
                            SignInKind.OpenRouter -> OpenRouterAuth.KEYS_PAGE
                            else -> ChatGptAuth.USAGE_URL
                        })
                    },
                    useAsMain = { vm.useAsMain(p.id) },
                    rename = { vm.renameProvider(p.id, it) },
                    updateBaseUrl = { vm.updateBaseUrl(p.id, it) },
                    saveHeaders = { headers, done -> vm.saveProviderHeaders(p.id, headers, done) },
                )
                if (page is ModelSubPage.AllModels) {
                    BackHandler { allModels = false }
                    AllModelsContent(ui, p, detailActions, onBack = { allModels = false })
                } else {
                    BackHandler { openProvider = null }
                    ProviderDetailContent(ui, p, detailActions, onBack = { openProvider = null })
                }
            }
        }
        is ModelSubPage.Advanced -> {
            BackHandler { advancedOpen = false }
            Page(stringResource(R.string.models_advanced), onBack = { advancedOpen = false }) {
                AdvancedModelsContent(ui, actions)
            }
        }
        is ModelSubPage.Fallbacks -> {
            BackHandler { fallbacksOpen = false }
            Page(stringResource(R.string.models_fallbacks), onBack = { fallbacksOpen = false }) {
                for (r in ModelRole.entries) FallbackSection(ui, r, actions.pickRoleFallback, actions.clearFallback, actions.moveFallback)
                // Models used as fallback when speech input or read-aloud fails also live here (the two purpose pages only pick which one)
                (liveVoiceCatalog?.takeIf { it.legacyMigrationComplete } ?: ui.sttCatalog)?.let { voiceCatalog ->
                    val voiceVm = com.wangzan101.mika.voice.ui.rememberVoiceCatalogViewModel(
                        remember { com.wangzan101.mika.voice.model.VoiceModelEnvironment.get(context) },
                    )
                    com.wangzan101.mika.voice.ui.VoiceFallbackSection(
                        com.wangzan101.mika.voice.model.VoiceCapability.STT, voiceCatalog, ui.providers, voiceVm,
                    )
                    com.wangzan101.mika.voice.ui.VoiceFallbackSection(
                        com.wangzan101.mika.voice.model.VoiceCapability.TTS, voiceCatalog, ui.providers, voiceVm,
                    )
                }
            }
        }
        is ModelSubPage.Groups -> {
            BackHandler { groupsOpen = false }
            ModelGroupsScreen(
                ui, onBack = { groupsOpen = false },
                onNew = { groupEditing = "" },
                onEdit = { groupEditing = it },
            )
        }
        is ModelSubPage.GroupEdit -> {
            BackHandler { groupEditing = null }
            ModelGroupEditorScreen(
                ui, page.id.takeIf { it.isNotEmpty() },
                onBack = { groupEditing = null },
                onSave = { vm.saveGroup(it) },
                onDelete = { vm.deleteGroup(it) },
                ensureConfig = { p, m -> vm.ensureConfig(p, m) },
                onSetContext = vm::setModelContext,
            )
        }
        is ModelSubPage.Providers -> {
            val close = { showProviders = false; providersFilter = null }
            BackHandler(onBack = close)
            Page(ModelsCopy.PROVIDERS, onBack = close) {
                val added = AddedVendors(ui.providers, liveVoiceCatalog, remember(ui.providers) { searchSettings?.get() })
                VendorProvidersSection(ui, actions, added, directoryActions, providersFilter ?: VendorFilter.All)
            }
        }
        is ModelSubPage.FallbackPick -> {
            val role = page.role
            val slot = page.slot
            BackHandler { pickingFallbackSlot = null; pickingFallbackRole = null }
            LaunchedEffect(role, slot) { vm.ensureListed(); vm.clearManualPick() }
            RolePickerContent(
                ui, role,
                RolePickerActions(
                    pick = { pid, model ->
                        vm.pickFallback(role, slot, pid, model) {
                            pickingFallbackSlot = null
                            pickingFallbackRole = null
                        }
                    },
                    pickManual = { pid, model ->
                        vm.pickFallbackManual(role, slot, pid, model) {
                            pickingFallbackSlot = null
                            pickingFallbackRole = null
                        }
                    },
                    addProvider = { providersFilter = VendorFilter.Chat; showProviders = true },
                ),
                onBack = { pickingFallbackSlot = null; pickingFallbackRole = null },
                titleOverride = ModelsCopy.fallbackLabel(role, slot),
                hintOverride = "",
                pickedOverride = { pid, model ->
                    ui.roles.fallbacks(role).getOrNull(slot)?.let { id -> ui.configs.firstOrNull { it.id == id } }
                        ?.let { it.providerId == pid && it.model == model } == true
                },
                exclude = { pid, model ->
                    val primaryCfg = ui.configs.firstOrNull { it.id == ui.roles.resolve(role) }
                    primaryCfg != null && primaryCfg.providerId == pid && primaryCfg.model == model
                },
                clearAction = { vm.clearFallback(role, slot); pickingFallbackSlot = null; pickingFallbackRole = null },
                clearSelected = ui.roles.fallbacks(role).getOrNull(slot) == null,
            )
        }
        is ModelSubPage.RolePick -> {
            val role = page.role
            BackHandler { picking = null }
            LaunchedEffect(role) { vm.ensureListed(); vm.clearManualPick() }
            RolePickerContent(
                ui, role,
                RolePickerActions(
                    pick = { pid, model -> vm.pick(role, pid, model) { picking = null } },
                    pickManual = { pid, model -> vm.pickManual(role, pid, model) { picking = null } },
                    choose = { vm.choose(role, it); picking = null },
                    chooseGroup = { vm.chooseGroup(role, it); picking = null },
                    manageGroups = { picking = null; groupsOpen = true },
                    addProvider = { providersFilter = VendorFilter.Chat; showProviders = true },
                ),
                onBack = { picking = null },
            )
        }
        is ModelSubPage.Main -> {
            if (ui.chatGptWelcome) ChatGptWelcome(vm::dismissChatGptWelcome)
            BackHandler(onBack = onBack)
            ModelSetupContent(ui, onboarding, actions, voiceChoice = voiceChoice, readAloudOn = voiceState?.enabled ?: false,
                liveVoiceCatalog = liveVoiceCatalog, onBack = onBack)
        }
    }
    }

    if (accountsSheet) AccountsSheet(
        ui, onOpen = { accountsSheet = false; signInSheet = it },
        openProvider = { accountsSheet = false; openProvider = it; allModels = false },
        dismiss = { accountsSheet = false },
    )
    signInSheet?.let { kind ->
        SignInSheet(
            ui, kind,
            SignInSheetActions(
                start = { k -> k.account?.let(vm::signInWithAccount) ?: vm.signInWithChatGpt() },
                cancel = { k -> if (k.account != null) vm.cancelAccountSignIn() else vm.cancelChatGptSignIn() },
                // Switch to API key: go to this provider's own key entry page
                useApiKey = { k ->
                    signInSheet = null
                    k.keyPreset?.let { preset ->
                        openKeyForm(com.wangzan101.mika.settings.Vendors.byPreset(preset)?.presets ?: listOf(preset), preset)
                    }
                },
                dismiss = {
                    signInSheet = null
                    // The failure reason has been seen; a sign-in still in progress is not interrupted
                    if (!ui.accountSignIn.running) vm.dismissAccountFailure()
                },
            ),
        )
    }
}

/** The two presets for local models. */
private val LOCAL_PRESETS = listOf("Ollama", "LM Studio")

/**
 * Sub-pages inside the model page: identity uses stable values (provider id, role, slot) so data changes do not replay the page-change animation;
 * [depth] decides the slide direction — main page 0, provider list and the pickers 1, details 1 (entered directly from the main page) or 2 (entered from the provider list), and all models one level deeper.
 */
private sealed class ModelSubPage(val depth: Int) {
    data object Main : ModelSubPage(0)
    /** "Advanced settings": entry to light model, reasoning effort, context, fallback models, model groups, decision model. */
    data object Advanced : ModelSubPage(1)
    data object Decision : ModelSubPage(2)
    /** "Providers" page (including the "Add provider" directory expanded below): one level deeper than the page that opened it. */
    data class Providers(val level: Int) : ModelSubPage(level)
    data object Groups : ModelSubPage(2)
    /** An empty id means creating a new group. */
    data class GroupEdit(val id: String) : ModelSubPage(3)
    data class AddProvider(val level: Int, val only: List<String>? = null) : ModelSubPage(level)
    data class Detail(val id: String, val level: Int) : ModelSubPage(level)
    data class AllModels(val id: String, val level: Int) : ModelSubPage(level)
    /** "Fallback models": failover chains for each role. */
    data object Fallbacks : ModelSubPage(2)
    data class FallbackPick(val role: ModelRole, val slot: Int, val fromFallbacks: Boolean = false) : ModelSubPage(if (fromFallbacks) 3 else 1)
    /** The light model is picked from "Advanced settings", one level deeper than the two roles reached straight from the main page. */
    data class RolePick(val role: ModelRole) : ModelSubPage(if (role == ModelRole.Light) 2 else 1)
}

/** All actions available on the main page. */
class ModelSetupActions(
    val selectPreset: (String) -> Unit = {},
    val setKind: (ProviderConfig.Kind) -> Unit = {},
    val setBaseUrl: (String) -> Unit = {},
    val setAccountId: (String) -> Unit = {},
    val setApiKey: (String) -> Unit = {},
    val setModel: (String) -> Unit = {},
    /** Turns "enter model name manually" on and off. */
    val setManual: (Boolean) -> Unit = {},
    val setName: (String) -> Unit = {},
    /** Account nickname entered when adding (see [com.wangzan101.mika.settings.Provider.nickname]). */
    val setNickname: (String) -> Unit = {},
    val testAndSave: () -> Unit = {},
    /** Save without testing (see [ModelSetupViewModel.saveWithoutTest]). */
    val saveUntested: () -> Unit = {},
    val openForm: () -> Unit = {},
    val closeForm: () -> Unit = {},
    val openProvider: (String) -> Unit = {},
    val pickRole: (ModelRole) -> Unit = {},
    val pickFallback: (Int) -> Unit = {},
    val pickRoleFallback: (ModelRole, Int) -> Unit = { _, _ -> },
    val clearFallback: (ModelRole, Int) -> Unit = { _, _ -> },
    val moveFallback: (ModelRole, Int, Int) -> Unit = { _, _, _ -> },
    /** Open the "Providers" page (connected providers + add form). */
    val openProviders: () -> Unit = {},
    /** Open the "Add provider" directory, pre-filtered by this. */
    val openDirectory: (VendorFilter) -> Unit = {},
    /** No providers yet during onboarding: the directory is shown directly on the page; tapping a vendor goes here. Not used in settings. */
    val directory: VendorDirectoryActions? = null,
    /** Open the "Speech to text" picker; when null this card is not shown (onboarding flow). */
    val openSpeech: (() -> Unit)? = null,
    /** Open the "Voice model" settings page; when null this card is not shown (onboarding flow). */
    val openVoice: (() -> Unit)? = null,
    /** Open the "Image model" settings page; when null this card is not shown (onboarding flow). */
    val openImage: (() -> Unit)? = null,
    /** Open the "Video model" settings page; when null this card is not shown (onboarding flow). */
    val openVideo: (() -> Unit)? = null,
    /** Open the "Fallback models" subpage (failover chains for each role). */
    val openFallbacks: () -> Unit = {},
    /** Open Token usage; when null the entry is not shown (onboarding flow). */
    val openUsage: (() -> Unit)? = null,
    /** Open the unified voice model catalog; when null the entry point is not shown (onboarding flow). */
    val openVoiceCatalog: (() -> Unit)? = null,
    /** Open the "Voice call" picker; when null it is not shown (onboarding flow). */
    val openCallMode: (() -> Unit)? = null,
    /** Independent opt-in decision service; the three model roles remain unchanged. */
    val openDecision: (() -> Unit)? = null,
    val next: () -> Unit = {},
    /** Open the explanation panel for signing in to one account. */
    val openSignIn: (SignInKind) -> Unit = {},
    /** Open the model group management page; the onboarding flow does not show the entry point. */
    val openGroups: () -> Unit = {},
    /** Open the "Advanced settings" subpage. */
    val openAdvanced: () -> Unit = {},
    /** Open "Web search"; when null this row is not shown (onboarding flow). */
    val openWebSearch: (() -> Unit)? = null,
    val setReasoningEffort: (ModelRole, String?) -> Unit = { _, _ -> },
    val setModelContext: (String, ModelContextSettings) -> Boolean = { _, _ -> false },
)

/**
 * Stateless main page, for easy testing. Changes take effect immediately (a passed test saves the provider, and a role applies as soon as it is chosen),
 * so when entered from settings the page only has Back; during onboarding "Next" sits at the bottom and hides when the keyboard appears to give the form more room.
 */
@Composable
fun ModelSetupContent(
    ui: ModelSetupUi, onboarding: Boolean, actions: ModelSetupActions,
    voiceChoice: VoiceChoice? = null, readAloudOn: Boolean = false,
    liveVoiceCatalog: VoiceCatalogSnapshot? = null, onBack: () -> Unit,
) {
    val c = MikaTheme.colors
    // Once the form is closed (saved after a passed test, or cancelled) nothing on the page needs typing, so dismiss the keyboard too
    val focus = LocalFocusManager.current
    LaunchedEffect(ui.showForm) { if (!ui.showForm) focus.clearFocus() }
    val onPick = actions.pickRole
    val scrollState = rememberSaveable(saver = androidx.compose.foundation.ScrollState.Saver) {
        androidx.compose.foundation.ScrollState(initial = 0)
    }
    PageBackground {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).windowInsetsPadding(WindowInsets.ime)) {
            TopBar(if (onboarding) ModelSetupCopy.TITLE else ModelsCopy.TITLE, MikaIcons.Back, onBack, stringResource(R.string.back))
            Column(Modifier.weight(1f).verticalScroll(scrollState).padding(horizontal = 16.dp)) {
                if (onboarding) {
                    PageIntro(ModelSetupCopy.LEAD)
                }
                // Onboarding connects providers before choosing models; settings shows roles first
                if (onboarding) {
                    ProvidersSection(ui, actions)
                    // With no providers yet the main model can't be picked: don't show this card, the page only does "pick a vendor"; once connected it follows right below providers
                    if (ui.providers.isNotEmpty()) {
                        RolesSection(ui, onPick)
                        FooterNote(ModelSetupCopy.ONBOARDING_NOTE)
                    }
                } else {
                    // Subtitle of the provider entry: state the provider count, plus the Key count when the pool has multiple Keys
                    val providerSubtitle = KeyPoolCopy.providersSubtitle(
                        ui.providers.size,
                        ui.providers.sumOf { p -> ui.providerKeyMap[p.id]?.size ?: 0 },
                    )
                    // Providers and Token usage share one card; the provider count is shown on the right
                    GroupCard {
                        ListRow(MikaIcons.Key, ModelsCopy.PROVIDERS, first = true, onClick = actions.openProviders) {
                            RowValue(providerSubtitle)
                            RowChevron()
                        }
                        actions.openUsage?.let { openUsage ->
                            ListRow(MikaIcons.Chart, UsageCopy.TITLE, onClick = openUsage) { RowChevron() }
                        }
                    }
                    // Note for when the provider was saved but the suggested model failed its test, plus "choose main model" (below the providers group during onboarding)
                    ProbeNote(ui, actions)
                    // After migrating to the voice catalog, the three roles and source accounts are consolidated into one "Voice" group; before migration the old scattered entries remain
                    // The settings page's vm carries no voice controller, so migration is read from the catalog itself
                    val voiceCatalog = liveVoiceCatalog?.takeIf { it.legacyMigrationComplete } ?: ui.sttCatalog
                    val hubOpen = voiceCatalog != null && actions.openSpeech != null && actions.openVoice != null &&
                        actions.openCallMode != null && actions.openVoiceCatalog != null
                    if (voiceCatalog != null && hubOpen) {
                        RolesSection(ui, onPick)
                        GenerateSection(actions.openImage, actions.openVideo)
                        VoiceHubSection(
                            voiceCatalog, ui.providers, readAloudOn,
                            onStt = actions.openSpeech!!, onTts = actions.openVoice!!,
                            onCallMode = actions.openCallMode!!,
                        )
                    } else {
                        RolesSection(ui, onPick, actions.openVoice, voiceChoice)
                        SpeechSection(ui, actions.openSpeech)
                        GenerateSection(actions.openImage, actions.openVideo)
                        VoiceCatalogSection(actions.openVoiceCatalog)
                    }
                    WebSearchSection(actions.openWebSearch)
                    // Tuning that works fine without setup (lightweight model, thinking effort, context, fallback model, model group, decision model) is gathered on one page
                    GroupCard {
                        ListRow(MikaIcons.Sliders, stringResource(R.string.models_advanced), stringResource(R.string.models_advanced_sub),
                            first = true, onClick = actions.openAdvanced, modifier = Modifier.testTag("models-advanced")) { RowChevron() }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
            // Measure the height the keyboard actually occupies; isImeVisible defaults to true before the system first reports, which would hide the button by mistake
            if (onboarding && WindowInsets.ime.getBottom(LocalDensity.current) == 0) {
                Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp)) {
                    ProgressDots(Onboarding.DOTS, Onboarding.dot(OnboardingStep.Model), Modifier.padding(bottom = 14.dp))
                    MikaButton(ModelSetupCopy.NEXT, actions.next, Modifier.fillMaxWidth().testTag("setup-next"), enabled = ui.canNext)
                    // Without a key or wanting to log in you can still enter the app: moves forward like "Next", same as "Later" on the phone setup step
                    MikaButton(
                        stringResource(R.string.phone_later), actions.next, Modifier.fillMaxWidth().testTag("setup-later"),
                        kind = ButtonKind.Text, size = ButtonSize.Medium,
                    )
                }
            }
        }
    }
}

/** Text for the model setup page (onboarding) and the add-provider form, as pure functions for easy testing. Role wording lives in [ModelsCopy]. */
object ModelSetupCopy {
    val TITLE: String get() = tr(R.string.model_setup_title)
    val LEAD: String get() = tr(R.string.model_setup_lead)
    val ONBOARDING_NOTE: String get() = tr(R.string.model_setup_onboarding_note)
    val CANCEL: String get() = tr(R.string.cancel)
    val KIND: String get() = tr(R.string.model_kind)
    val BASE_URL: String get() = tr(R.string.model_base_url)
    val NAME: String get() = tr(R.string.model_provider_name)
    val NAME_HINT: String get() = tr(R.string.model_provider_name_hint)
    const val API_KEY = "API Key"
    val KEY_OPTIONAL: String get() = tr(R.string.model_key_optional)
    /** The large Key input: several keys can be pasted at once, separated by commas or newlines, and they rotate automatically. */
    val KEY_POOL_HINT: String get() = tr(R.string.model_key_pool_hint)
    val KEY_INVISIBLE_REMOVED: String get() = tr(R.string.model_key_invisible_removed)
    val KEY_ILLEGAL: String get() = tr(R.string.model_key_illegal_chars)
    val KEY_WEBSITE: String get() = tr(R.string.model_key_website)
    val TEST_AND_SAVE: String get() = tr(R.string.model_test_save)
    val TESTING: String get() = tr(R.string.model_testing)
    val PICK_MAIN: String get() = tr(R.string.model_pick_main)
    val SELF_HOSTED_NOTE: String get() = tr(R.string.model_self_hosted_note)
    val MODEL_NAME: String get() = tr(R.string.model_manual_name)
    val MANUAL_ON: String get() = tr(R.string.model_manual_on)
    val MANUAL_OFF: String get() = tr(R.string.model_manual_off)
    val SAVE_UNTESTED: String get() = tr(R.string.model_save_untested)
    val SAVE_UNTESTED_TITLE: String get() = tr(R.string.model_save_untested_title)
    val SAVE_UNTESTED_BODY: String get() = tr(R.string.model_save_untested_body)
    val SAVE_UNTESTED_CONFIRM: String get() = tr(R.string.model_save_untested_confirm)

    /** Example given when entering a model name manually, per protocol kind (each provider formats model names differently). */
    fun modelExample(kind: ProviderConfig.Kind): String = tr(
        when (kind) {
            ProviderConfig.Kind.Gemini -> R.string.model_example_gemini
            ProviderConfig.Kind.Anthropic -> R.string.model_example_anthropic
            ProviderConfig.Kind.OpenAiResponses, ProviderConfig.Kind.ChatGpt -> R.string.model_example_openai
            ProviderConfig.Kind.Xai -> R.string.model_example_grok
            ProviderConfig.Kind.OpenAiCompat -> R.string.model_example_compat
            ProviderConfig.Kind.OpenCodeGo -> R.string.model_example_opencode
        },
    )

/** Suggestion when the custom URL is some provider's official URL; adds a sentence when the protocol does not match that provider. */
    fun presetSuggestion(f: AddForm): String {
        val preset = f.suggestedPreset ?: return ""
        val match = tr(R.string.model_preset_match, preset.label)
        return if (!f.presetKindMismatch) match
        else match + tr(R.string.sentence_sep) + tr(R.string.model_preset_kind_mismatch, preset.label, ModelsCopy.kindLabel(preset.kind), ModelsCopy.kindLabel(f.kind))
    }

    fun usePreset(label: String) = tr(R.string.model_use_preset, label)
    val NEXT: String get() = tr(R.string.next)

    fun failed(reason: String) = tr(R.string.model_failed, reason)

    /** Model capability tags: (text, whether to use the accent color). Tagged "unconfirmed" when the API did not report it, the user did not say, and it was inferred from the preset. For reference only; it never blocks a choice. */
    fun tags(o: ModelOption, forVision: Boolean = false): List<Pair<String, Boolean>> = buildList {
        val caps = o.capabilities
        val visionKnown = o.visionKnown || o.visionByUser != null
        if (o.typed) add(tr(R.string.cap_typed) to false)
        if (forVision) {
            add((if (visionKnown) tr(R.string.cap_vision) else tr(R.string.cap_vision_unconfirmed)) to false)
        } else {
            when {
                !caps.toolCalls -> add(tr(R.string.cap_no_tools) to false)
                o.toolCallsKnown -> add(tr(R.string.cap_tools) to true)
                else -> add(tr(R.string.cap_tools_unconfirmed) to false)
            }
            if (caps.vision && visionKnown) add(tr(R.string.cap_vision) to false)
        }
        if (caps.reasoning) add(tr(R.string.cap_reasoning) to false)
        if (o.contextKnown) add(ModelOptions.contextLabel(caps.contextTokens) to false)
    }
}
