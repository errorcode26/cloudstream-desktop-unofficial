package com.lagradost.cloudstream3.desktop.ui.navigation

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.stack.ChildStack
import com.arkivanov.decompose.router.stack.StackNavigation
import com.arkivanov.decompose.router.stack.bringToFront
import com.arkivanov.decompose.router.stack.childStack
import com.arkivanov.decompose.router.stack.navigate
import com.arkivanov.decompose.router.stack.pop
import com.arkivanov.decompose.router.stack.popTo
import com.arkivanov.decompose.router.stack.push
import com.arkivanov.decompose.router.stack.replaceAll
import com.arkivanov.decompose.value.Value
import com.arkivanov.decompose.value.subscribe
import com.lagradost.cloudstream3.desktop.ui.theme.DefaultLandingScreen

fun DefaultLandingScreen.toConfig(): Config = when (this) {
    DefaultLandingScreen.HOME -> Config.Home
    DefaultLandingScreen.EXPLORE -> Config.Explore
    DefaultLandingScreen.MANGA -> Config.MangaHome
    DefaultLandingScreen.LIBRARY -> Config.Library
    DefaultLandingScreen.SEARCH -> Config.Search
    DefaultLandingScreen.DOWNLOADS -> Config.Downloads
    DefaultLandingScreen.HISTORY -> Config.History
}

class DefaultRootComponent(
    componentContext: ComponentContext,
    initialConfiguration: Config = Config.Home,
) : RootComponent, ComponentContext by componentContext {

    private var homeAnchor: Config = if (isTopLevelDestination(initialConfiguration)) {
        initialConfiguration
    } else {
        Config.Home
    }

    private val navigation = StackNavigation<Config>()
    private val forwardStack = ArrayDeque<Config>()

    override val canGoForward: Boolean
        get() = forwardStack.isNotEmpty()

    private companion object {
        const val MAX_FORWARD_HISTORY = 32
    }

    // Currently we don't serialize state, so we just use plain class name as serializer (which is allowed if not using StateKeeper serialization)
    // If we wanted to serialize, we would provide a kotlinx.serialization.KSerializer for Config,
    // but on desktop process death restoration isn't strictly necessary.
    override val childStack: Value<ChildStack<Config, RootComponent.Child>> =
        childStack(
            source = navigation,
            serializer = null,
            initialConfiguration = initialConfiguration,
            handleBackButton = true, // Pops the stack on back button press
            childFactory = ::createChild,
        )

    init {
        childStack.subscribe { stack ->
            when (val config = stack.active.configuration) {
                is Config.Home -> com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.updateBrowsing("Home")
                is Config.Explore -> com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.updateBrowsing("Explore")
                is Config.Search -> com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.updateBrowsing("Search")
                is Config.Library -> com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.updateBrowsing("Library")
                is Config.Downloads -> com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.updateBrowsing("Downloads")
                is Config.History -> com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.updateBrowsing("History")
                is Config.Extensions -> com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.updateBrowsing("Extensions")
                is Config.Settings -> com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.updateBrowsing("Settings")
                is Config.Details -> com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.updateBrowsing("Details", config.preloadedName)
                is Config.CategoryGrid -> com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.updateBrowsing("Catalog", config.title)
                is Config.Person -> com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.updateBrowsing("Person", config.name)
                is Config.Studio -> com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.updateBrowsing(if (config.isNetwork) "Network" else "Studio", config.name)
                is Config.FullCast -> com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.updateBrowsing("Cast & Crew", config.mediaTitle)
                is Config.Links -> com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.updateBrowsing("Streams", config.history.showName)
                is Config.ProfileEdit -> com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.updateBrowsing(
                    if (config.profileId == null) "Create Profile" else "Edit Profile",
                )
                is Config.MangaHome -> com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.updateBrowsing("Manga")
                is Config.MangaDetails -> com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.updateBrowsing("Manga", config.manga.title)
                is Config.MangaReader -> com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.updateBrowsing("Reading ${config.manga.title}", config.chapter.name)
            }
        }
    }

    private fun createChild(config: Config, componentContext: ComponentContext): RootComponent.Child =
        when (config) {
            is Config.Home -> RootComponent.Child.Home(
                com.lagradost.cloudstream3.desktop.ui.navigation.components.HomeComponent(componentContext, rootInstanceKeeper = this.instanceKeeper),
            )
            is Config.Explore -> RootComponent.Child.Explore(
                com.lagradost.cloudstream3.desktop.ui.navigation.components.ExploreComponent(componentContext, rootInstanceKeeper = this.instanceKeeper),
            )
            is Config.History -> RootComponent.Child.History(
                com.lagradost.cloudstream3.desktop.ui.navigation.components.HistoryComponent(componentContext),
            )
            is Config.Search -> RootComponent.Child.Search(
                com.lagradost.cloudstream3.desktop.ui.navigation.components.SearchComponent(componentContext, rootInstanceKeeper = this.instanceKeeper),
            )
            is Config.Extensions -> RootComponent.Child.Extensions(
                com.lagradost.cloudstream3.desktop.ui.navigation.components.ExtensionsComponent(componentContext, config.initialTab, rootInstanceKeeper = this.instanceKeeper),
            )
            is Config.Library -> RootComponent.Child.Library(
                com.lagradost.cloudstream3.desktop.ui.navigation.components.LibraryComponent(componentContext, rootInstanceKeeper = this.instanceKeeper),
            )
            is Config.Downloads -> RootComponent.Child.Downloads(
                com.lagradost.cloudstream3.desktop.ui.navigation.components.DownloadsComponent(componentContext, rootInstanceKeeper = this.instanceKeeper),
            )
            is Config.Settings -> RootComponent.Child.Settings(
                com.lagradost.cloudstream3.desktop.ui.navigation.components.SettingsComponent(componentContext, rootInstanceKeeper = this.instanceKeeper),
            )
            is Config.Details -> RootComponent.Child.Details(
                com.lagradost.cloudstream3.desktop.ui.navigation.components.DetailsComponent(componentContext, config),
            )
            is Config.CategoryGrid -> RootComponent.Child.CategoryGrid(
                com.lagradost.cloudstream3.desktop.ui.navigation.components.CategoryGridComponent(
                    componentContext = componentContext,
                    providerName = config.providerName,
                    title = config.title,
                ),
            )
            is Config.Person -> RootComponent.Child.Person(
                com.lagradost.cloudstream3.desktop.ui.navigation.components.PersonComponent(
                    componentContext = componentContext,
                    config = config,
                ),
            )
            is Config.Studio -> RootComponent.Child.Studio(
                com.lagradost.cloudstream3.desktop.ui.navigation.components.StudioComponent(
                    componentContext = componentContext,
                    config = config,
                ),
            )
            is Config.FullCast -> RootComponent.Child.FullCast(
                com.lagradost.cloudstream3.desktop.ui.navigation.components.FullCastComponent(
                    componentContext = componentContext,
                    config = config,
                ),
            )
            is Config.Links -> RootComponent.Child.Links(
                com.lagradost.cloudstream3.desktop.ui.navigation.components.LinksComponent(
                    componentContext = componentContext,
                    config = config,
                ),
            )
            is Config.ProfileEdit -> RootComponent.Child.ProfileEdit(
                com.lagradost.cloudstream3.desktop.ui.navigation.components.ProfileEditComponent(
                    componentContext = componentContext,
                    config = config,
                ),
            )
            is Config.MangaHome -> RootComponent.Child.MangaHome(
                com.lagradost.cloudstream3.desktop.ui.navigation.components.MangaHomeComponent(
                    componentContext = componentContext,
                    rootInstanceKeeper = this.instanceKeeper,
                ),
            )
            is Config.MangaDetails -> RootComponent.Child.MangaDetails(
                com.lagradost.cloudstream3.desktop.ui.navigation.components.MangaDetailsComponent(
                    componentContext = componentContext,
                    config = config,
                ),
            )
            is Config.MangaReader -> RootComponent.Child.MangaReader(
                com.lagradost.cloudstream3.desktop.ui.navigation.components.MangaReaderComponent(
                    componentContext = componentContext,
                    config = config,
                ),
            )
        }

    @OptIn(com.arkivanov.decompose.DelicateDecomposeApi::class)
    override fun push(config: Config) {
        forwardStack.clear()
        navigation.push(config)
    }

    override fun pop() {
        val current = childStack.value
        if (current.backStack.isEmpty()) return
        if (forwardStack.size >= MAX_FORWARD_HISTORY) {
            forwardStack.removeFirst()
        }
        forwardStack.addLast(current.active.configuration)
        navigation.pop()
    }

    override fun forward(): Boolean {
        val target = forwardStack.removeLastOrNull() ?: return false
        when {
            target == homeAnchor -> navigation.replaceAll(homeAnchor)
            isTopLevelDestination(target) -> navigation.navigate { listOf(homeAnchor, target) }
            else -> navigation.navigate { stack -> stack.filterNot { it == target } + target }
        }
        return true
    }

    override fun popTo(index: Int) {
        forwardStack.clear()
        navigation.popTo(index)
    }

    override fun replaceAll(config: Config) {
        forwardStack.clear()
        navigation.replaceAll(config)
    }

    fun setLandingRoot(config: Config) {
        forwardStack.clear()
        homeAnchor = if (isTopLevelDestination(config)) config else Config.Home
        navigation.replaceAll(homeAnchor)
    }

    override fun bringToFront(config: Config) {
        if (childStack.value.active.configuration != config) {
            forwardStack.clear()
        }
        when {
            config == homeAnchor -> {
                navigation.replaceAll(homeAnchor)
            }
            isTopLevelDestination(config) -> {
                // Top-level Dock destinations stay anchored directly to the landing screen
                // so pressing Back returns cleanly to the configured start tab.
                navigation.navigate { listOf(homeAnchor, config) }
            }
            else -> {
                navigation.bringToFront(config)
            }
        }
    }
}
