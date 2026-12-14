package org.espetro;

/**
 * 客户端专属事件处理器
 * 所有客户端类引用均使用全限定名，不 import 到顶层避免服务端常量池解析
 * 
 * 通过 DistExecutor 程序化注册，不再用 @Mod.EventBusSubscriber 注解
 * （注解扫描会触发服务端类加载导致 DEDICATED_SERVER 错误）
 */
public class EspetroClient {
    private static boolean tutorialExitMouseWasDown;

    /**
     * 客户端初始化 —— 由 Espetro 主类通过 DistExecutor 调用，仅在 CLIENT 侧执行
     */
    @SuppressWarnings({"unchecked", "removal"})
    public static void init() {
        // 本分支不再内置任何客户端资源（FancyMenu 布局、编制头像、地图预览都由外部提供）。
        // 注册 MOD 事件总线（快捷键注册）
        // FMLJavaModLoadingContext.get() 在 Forge 1.20+ 已过时，但 1.20.1 仍可用
        net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext.get().getModEventBus()
            .addListener(EspetroClient::registerKeyBindings);
        net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext.get().getModEventBus()
            .addListener(EspetroClient::registerReloadListeners);
        net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext.get().getModEventBus()
            .addListener(EspetroClient::onClientSetup);

        org.espetro.client.gui.ClientUiCommands.initialize(
            net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext.get().getModEventBus());

        // 注册 FORGE 事件总线（Tick + HUD 渲染 + 隐藏玩家名字）
        net.minecraftforge.common.MinecraftForge.EVENT_BUS
            .addListener(EspetroClient::onClientTick);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS
            .addListener(org.espetro.client.gui.VanillaHudLayout::onClientTick);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS
            .addListener(org.espetro.client.gui.VanillaHudLayout::onRenderOverlayPre);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS
            .addListener(EspetroClient::onRenderOverlay);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS
            .addListener(org.espetro.client.gui.TacticalHud::positionChat);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS
            .addListener(EspetroClient::onClientLogout);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS
            .addListener(EspetroClient::onRenderNameTag);

        org.espetro.client.gui.TacticalRadialController.initialize();
        org.espetro.client.gui.RadioRadialController.initialize();
        org.espetro.client.gui.VehicleWheelController.initialize();
        org.espetro.client.gui.ResupplyRadialController.initialize();
        org.espetro.client.gui.FixedWeaponWheelController.initialize();
        org.espetro.client.gui.VehicleSupplyHud.register();
        org.espetro.client.vehicle.VehicleMountClientGate.register();
        org.espetro.client.vehicle.DismountGate.register();
        org.espetro.client.vehicle.SeatSwitchGate.register();
        org.espetro.client.gui.FobSupplyHud.register();
        net.minecraftforge.common.MinecraftForge.EVENT_BUS
            .addListener(org.espetro.client.gui.AuraTipAboveScreen::onScreenRenderPost);
        // 局内可配置小贴士：最高层级渲染（HUD 与所有 GUI 之上）与最高优先级 Y 关闭拦截
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(
            net.minecraftforge.eventbus.api.EventPriority.HIGHEST,
            org.espetro.client.gui.InGameTipManager::onScreenKeyPressedPre);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(
            net.minecraftforge.eventbus.api.EventPriority.HIGHEST,
            org.espetro.client.gui.InGameTipManager::onKeyInput);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(
            net.minecraftforge.eventbus.api.EventPriority.LOWEST,
            org.espetro.client.gui.InGameTipOverlay::onRenderHudPost);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(
            net.minecraftforge.eventbus.api.EventPriority.LOWEST,
            org.espetro.client.gui.InGameTipOverlay::onScreenRenderPost);
        // 用原生 2:1 毛玻璃多人游戏界面替换原版 JoinMultiplayerScreen
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(
            EspetroClient::onScreenOpening);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS
            .addListener(org.espetro.client.EquipZoneRenderer::onRenderLevel);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS
            .addListener(EspetroClient::onRightClickBlock);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS
            .addListener(org.espetro.client.LeaderOverheadRenderer::onRenderLevelStage);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS
            .addListener(org.espetro.client.FortificationPlacementController::onInteraction);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS
            .addListener(org.espetro.client.FortificationPlacementController::render);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS
            .addListener(org.espetro.client.FortificationWandOverlay::render);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS
            .addListener(org.espetro.client.FortificationWandOverlay::renderHud);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS
            .addListener(org.espetro.client.splash.SplashVideoController::onScreenInit);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS
            .addListener(org.espetro.client.splash.SplashEarlyRenderer::onClientTick);
        net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext.get().getModEventBus()
            .addListener(EspetroClient::onSoundEngineLoad);
    }

    /** 原版声音引擎加载完成后才允许碰 OpenAL。 */
    public static void onSoundEngineLoad(
        net.minecraftforge.client.event.sound.SoundEngineLoadEvent event) {
        // Forge also fires this event from the constructor, before OpenAL initialization.
        boolean loaded = ((org.espetro.mixin.client.SoundEngineStateAccessor) event.getEngine()).espetro$isLoaded();
        org.espetro.client.splash.SplashWavAudio.setAlReady(loaded);
    }

    // ==================== 事件处理方法 ====================

    @SuppressWarnings("deprecation")
    private static void onClientSetup(net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent event) {
        event.enqueueWork(() -> net.minecraft.client.renderer.ItemBlockRenderTypes.setRenderLayer(
            org.espetro.bastion.BastionItems.ON_BUILDING_BLOCK,
            net.minecraft.client.renderer.RenderType.cutout()));
    }

    private static void registerKeyBindings(net.minecraftforge.client.event.RegisterKeyMappingsEvent event) {
        net.minecraft.client.KeyMapping keyTeam = new net.minecraft.client.KeyMapping(
            "key.espetro.team", org.lwjgl.glfw.GLFW.GLFW_KEY_CAPS_LOCK, "key.categories.espetro");
        net.minecraft.client.KeyMapping keyClass = new net.minecraft.client.KeyMapping(
            "key.espetro.class", org.lwjgl.glfw.GLFW.GLFW_KEY_CAPS_LOCK, "key.categories.espetro");
        net.minecraft.client.KeyMapping keyRadial = new net.minecraft.client.KeyMapping(
            "key.espetro.radial", org.lwjgl.glfw.GLFW.GLFW_KEY_T, "key.categories.espetro");
        // 工事预览时按 R 顺时针旋转 90°（非预览状态无作用）
        net.minecraft.client.KeyMapping keyFortRotate = new net.minecraft.client.KeyMapping(
            "key.espetro.fort_rotate", org.lwjgl.glfw.GLFW.GLFW_KEY_R, "key.categories.espetro");
        // 有局内小贴士显示时优先消费 Y 关闭小贴士，不切换小队名单
        net.minecraft.client.KeyMapping keyDismissTip = new net.minecraft.client.KeyMapping(
            "key.espetro.dismiss_tip", org.lwjgl.glfw.GLFW.GLFW_KEY_Y, "key.categories.espetro");
        event.register(keyTeam);
        event.register(keyClass);
        event.register(keyRadial);
        event.register(keyFortRotate);
        event.register(keyDismissTip);
        event.register(org.espetro.client.gui.TacticalHud.TOGGLE);
        Espetro.KEY_TEAM = keyTeam;
        Espetro.KEY_CLASS = keyClass;
        Espetro.KEY_RADIAL = keyRadial;
        Espetro.KEY_FORT_ROTATE = keyFortRotate;
        Espetro.KEY_DISMISS_TIP = keyDismissTip;
    }

    private static void registerReloadListeners(
            net.minecraftforge.client.event.RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((net.minecraft.server.packs.resources.ResourceManagerReloadListener)
            resourceManager -> {
                org.espetro.client.gui.HudTextMetrics.onResourceReload();
                org.espetro.client.gui.FobSupplyHud.onResourceReload();
            });
    }

    private static void onClientTick(net.minecraftforge.event.TickEvent.ClientTickEvent event) {
        if (event.phase != net.minecraftforge.event.TickEvent.Phase.END) return;
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc == null) return;
        org.espetro.client.gui.TacticalHud.tick(mc);

        net.minecraft.client.KeyMapping radialKey =
            Espetro.KEY_RADIAL instanceof net.minecraft.client.KeyMapping key ? key : null;
        org.espetro.client.gui.TacticalRadialController.tick(mc, radialKey);
        org.espetro.client.gui.RadioRadialController.tick(mc);
        org.espetro.client.gui.VehicleWheelController.tick(mc);
        org.espetro.client.gui.ResupplyRadialController.tick();
        org.espetro.client.FortificationPlacementController.tick(mc);
        org.espetro.client.FixedWeaponInteractController.tick(mc);
        org.espetro.client.gui.FixedWeaponWheelController.tick();
        org.espetro.client.gui.TutorialOverlay.tick();
        org.espetro.client.audio.ClientFormationAudioManager.tick(mc);
        // 载具/补给站实体补加：区块未 FULL 时被暂存的实体在此重试补加（方案 A）
        org.espetro.client.vehicle.ClientEntityRetryQueue.retry(mc);
        // 无 Screen 时左下「退出教程」点击（有 Screen 时由 EspetroMenuScreen 处理）
        if (org.espetro.client.gui.TutorialClientController.isActive() && mc.screen == null) {
            boolean down = org.lwjgl.glfw.GLFW.glfwGetMouseButton(
                mc.getWindow().getWindow(), org.lwjgl.glfw.GLFW.GLFW_MOUSE_BUTTON_LEFT)
                == org.lwjgl.glfw.GLFW.GLFW_PRESS;
            if (down && !tutorialExitMouseWasDown) {
                double scale = mc.getWindow().getGuiScale();
                double mx = mc.mouseHandler.xpos() / scale;
                double my = mc.mouseHandler.ypos() / scale;
                org.espetro.client.gui.TutorialHudOverlay.mouseClicked(mx, my, 0);
            }
            tutorialExitMouseWasDown = down;
        } else {
            tutorialExitMouseWasDown = false;
        }

        if (mc.player == null) return;

        // K键 - 请求游戏状态后打开对应界面（不直接打开，先请求服务端）
        if (Espetro.KEY_TEAM != null && ((net.minecraft.client.KeyMapping) Espetro.KEY_TEAM).consumeClick()) {
            if (mc.screen == null) {
                // 发送请求到服务端，服务端会返回 GameStateResponsePacket
                // 客户端在收到响应后根据状态决定是否打开界面
                org.espetro.network.NetworkManager.requestGameState();
            }
        }
        // J键 - 主城打开组队面板，对战中请求职业选择
        if (Espetro.KEY_CLASS != null && ((net.minecraft.client.KeyMapping) Espetro.KEY_CLASS).consumeClick()) {
            if (mc.screen != null) return;
            org.espetro.client.gui.ClientGameState.tryOpenJKeyScreen();
        }
    }

    /** 右键己方 Radio：更换职业已移至弹药箱，此处不再打开轮盘。 */
    private static void onRightClickBlock(net.minecraftforge.event.entity.player.PlayerInteractEvent.RightClickBlock event) {
        if (!event.getLevel().isClientSide()) {
            return;
        }
        net.minecraft.world.level.block.state.BlockState state = event.getLevel().getBlockState(event.getPos());
        if (!(state.getBlock() instanceof org.espetro.bastion.RadioBlock)) {
            return;
        }
        if (org.espetro.client.FortificationPlacementController.isPreviewing()
            || event.getEntity().getMainHandItem().getItem()
                == net.minecraft.world.item.Items.IRON_SHOVEL) {
            return;
        }
    }

    private static void onRenderOverlay(net.minecraftforge.client.event.RenderGuiEvent.Post event) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc == null || mc.level == null) {
            return;
        }
        if (mc.screen == null) {
            org.espetro.client.gui.EspetroHudOverlay.render(
                event.getGuiGraphics(), mc, event.getPartialTick());
        }
        org.espetro.client.gui.TutorialHudOverlay.render(
            event.getGuiGraphics(), mc, event.getPartialTick());
    }

    private static void onClientLogout(net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) {
        org.espetro.client.gui.TacticalHud.reset();
        org.espetro.client.gui.ClientGameState.setCurrentPhase(org.espetro.team.GamePhase.LOBBY);
        org.espetro.client.gui.ClientTacticalState.updateSquads(java.util.List.of(), -1, java.util.List.of(), 10.0);
        org.espetro.client.gui.MatchScoreboardScreen.updateStats(null);
        org.espetro.client.gui.FobSupplyHud.clear();
        org.espetro.client.gui.OutpostSupplyHud.clear();
        org.espetro.client.gui.InGameTipManager.onClientLogout();
    }

    private static void onScreenOpening(net.minecraftforge.client.event.ScreenEvent.Opening event) {
        if (event.getNewScreen() instanceof net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen) {
            event.setNewScreen(new org.espetro.client.gui.MultiplayerBrowserScreen(event.getCurrentScreen()));
        }
    }

    /**
     * 主城显示全员白色名牌；对战阶段按战术规则仅显示队友名牌。
     */
    private static void onRenderNameTag(net.minecraftforge.client.event.RenderNameTagEvent event) {
        org.espetro.client.TeammateNameTagRenderer.onRenderNameTag(event);
    }
}
