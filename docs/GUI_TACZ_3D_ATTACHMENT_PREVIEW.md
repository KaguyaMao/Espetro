# GUI 中渲染带配件的 3D 枪械

本文记录 Espetro 在 Minecraft Forge 1.20.1 上的主城职业装备预览实现，TaCZ 接口按项目核对过的 1.1.8 版本说明。代码取自 Espetro 提交 `410be2f6`，服务端和界面部分摘录相关方法，渲染器附完整类。

## 数据和渲染流程

1. 服务端解析选定职业的各个变体，从实际初始装备与补给配置取出 `ItemStack`。
2. 对每个装备条目发送枪械 ID 和完整物品栈的 SNBT。枪械 ID 用于查基础参数，SNBT 用于还原枪身外观及配件。
3. 客户端按装备行保存还原后的物品栈。点击职业装备行时，将该行的物品栈送进武器详情预览。
4. 预览区以 TaCZ 工作台使用的 `ItemDisplayContext.FIXED` 上下文绘制。TaCZ 根据同一个物品栈解析枪械、外观和配件，并把配件绘制到对应的模型挂点。

## 1. 服务端保留职业配置中的完整物品栈

`LobbyQueryPacket.kitPreview` 逐变体调用 `ClassLoadoutPreviewResolver.resolve`，收集主手、副手和携带栏。补给条目使用 `ResupplySessionManager.previewItems`，也保留栈的预览数据。服务端把实际数量单独存入 `count`，序列化前只把副本的数量设为 1，避免改动真实装备。

每项 SNBT 上限为 4,096 个字符，整个职业响应中所有变体共用 65,536 个字符的 SNBT 预算。被跳过的 SNBT 仍可通过 `itemId` 与 `_gun` 回退到基础物品。整个响应另有 524,288 字节上限。网络传的是栈数据，几何、材质和配件资源由客户端安装的枪包提供。

以项目预览数据中的 QBZ-191 瞄具变体为例，`GunId` 识别枪型，`AttachmentSCOPE` 保存完整的瞄具物品。这份示例使用的 `AttachmentId` 为 `cib:qmk171`。

```snbt
{
  id: "tacz:modern_kinetic_gun",
  Count: 1b,
  tag: {
    GunId: "cib:qbz191",
    AttachmentSCOPE: {
      id: "tacz:attachment",
      Count: 1b,
      tag: {AttachmentId: "cib:qmk171"}
    }
  }
}
```

### LobbyQueryPacket.java


```java
    private static JsonObject kitPreview(ServerPlayer player, FactionDataLoader.ClassKitData kit) {
        if (kit == null) return null;
        var view = new JsonObject();
        view.addProperty("name", kit.name);
        view.addProperty("description", kit.description);
        view.addProperty("role", kit.role);
        view.addProperty("icon", kit.icon);
        var variants = new JsonObject();
        view.add("variants", variants);
        if (kit.variants == null) return view;

        int remainingPreviewChars = KIT_ITEM_PREVIEW_BUDGET;
        for (var entry : kit.variants.entrySet()) {
            var variant = entry.getValue();
            var data = new JsonObject();
            data.addProperty("name", variant.name);
            data.addProperty("description", variant.description);
            var inventory = new JsonArray();
            var preview = ClassLoadoutPreviewResolver.resolve(player.server, kit, variant);
            var carried = new ArrayList<ItemStack>(preview.inventory.size() + 2);
            carried.add(preview.mainHand);
            carried.add(preview.offHand);
            carried.addAll(preview.inventory);
            for (var stack : carried) {
                if (stack.isEmpty()) continue;
                var row = itemPreview(stack, stack.getCount());
                remainingPreviewChars -= addStackPreview(row, stack, remainingPreviewChars);
                inventory.add(row);
            }
            data.add("inventory", inventory);
            var supplies = new JsonArray();
            for (var supply : ResupplySessionManager.previewItems(variant.resupply)) {
                var stack = supply.stack();
                var row = itemPreview(stack, supply.count());
                row.addProperty("max", supply.max());
                row.addProperty("ammoCost", supply.ammoCost());
                if (!supply.unavailableReason().isEmpty()) {
                    row.addProperty("unavailable", supply.unavailableReason());
                    if (stack.isEmpty() && supply.configuredId() != null && !supply.configuredId().isBlank()) {
                        row.addProperty("name", Component.Serializer.toJson(Component.literal(supply.configuredId())));
                    }
                }
                remainingPreviewChars -= addStackPreview(row, stack, remainingPreviewChars);
                supplies.add(row);
            }
            data.add("resupply", supplies);
            if (variant.resupply != null && variant.resupply.ammoCost != null) {
                data.addProperty("resupplyAmmoCost", Math.max(0, variant.resupply.ammoCost));
            }
            variants.add(entry.getKey(), data);
        }
        return view;
    }

    private static JsonObject itemPreview(ItemStack stack, int count) {
        var row = new JsonObject();
        row.addProperty("count", count);
        if (stack.isEmpty()) {
            row.addProperty("name", Component.Serializer.toJson(Component.literal("补给项目")));
            return row;
        }
        row.addProperty("itemId", BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
        CompoundTag tag = stack.getTag();
        String gunName = null;
        if (tag != null && tag.contains("GunId", Tag.TAG_STRING)) {
            String gun = tag.getString("GunId");
            row.addProperty("_gun", gun);
            gunName = LobbyEquipmentData.gunName(gun);
        }
        Component name = gunName == null || gunName.isBlank() ? stack.getHoverName() : Component.translatable(gunName);
        row.addProperty("name", Component.Serializer.toJson(name));
        return row;
    }

    private static int addStackPreview(JsonObject row, ItemStack stack, int remaining) {
        if (remaining <= 0 || stack.isEmpty() || !stack.hasTag()) return 0;
        // Count is carried separately; normalize the item template for rendering.
        var visual = stack.copy();
        visual.setCount(1);
        String data = visual.save(new CompoundTag()).toString();
        if (data.length() > Math.min(remaining, MAX_ITEM_PREVIEW_CHARS)) return 0;
        row.addProperty("stack", data);
        return data.length();
    }
```

## 2. 客户端还原物品栈并绑定装备行

`LobbyUi.previewStack` 先用 `TagParser.parseTag` 和 `ItemStack.of` 还原整个栈。SNBT 缺失、解析失败或物品不可用时，尝试通过注册表还原基础物品。武器条目优先使用还原栈里的 `GunId`，其次使用服务端的 `_gun` 字段。

职业变体列表重建时清空旧的 `guns` 和 `kitGunStacks`，然后依次重新填充初装和补给。每个枪械条目的键是 `inventory:<索引>` 或 `resupply:<索引>`。这样同为 `cib:qbz191` 的两条装备也各自持有完整的配件栈。点击时，`selectedGunRow` 用于取出具体栈，`equipmentSelection` 则保存枪型 ID 并用于请求基础数据。

### LobbyUi.java


```java
    static ItemStack previewStack(String snbt, String itemId) {
        if (!snbt.isBlank() && snbt.length() <= 65536) {
            try {
                ItemStack stack = ItemStack.of(TagParser.parseTag(snbt));
                if (!stack.isEmpty()) return stack;
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException | RuntimeException ignored) {
                // A registry icon is enough for an item with unreadable supplemental data.
            }
        }
        if (itemId.isBlank()) return ItemStack.EMPTY;
        var id = ResourceLocation.tryParse(itemId);
        return id == null ? ItemStack.EMPTY : BuiltInRegistries.ITEM.getOptional(id).map(ItemStack::new).orElse(ItemStack.EMPTY);
    }
```

### LobbyScreen.java


```java
    private int kitItems(ScrollableList view, com.google.gson.JsonArray items, int w, int y, boolean resupply) {
        if (items == null) return y;
        for (int index = 0; index < items.size(); index++) {
            var item = items.get(index).getAsJsonObject();
            var component = Component.Serializer.fromJson(field(item, "name"));
            String name = component == null ? "" : component.getString();
            String itemId = field(item, "itemId");
            String gunKey = field(item, "_gun");
            ItemStack stack = LobbyUi.previewStack(field(item, "stack"), itemId);
            var tag = stack.getTag();
            if (tag != null && tag.contains("GunId", Tag.TAG_STRING)) gunKey = tag.getString("GunId");
            ResourceLocation gun = gunKey.isBlank() ? null : ResourceLocation.tryParse(gunKey);
            Runnable action = null;
            if (gun != null) {
                if (stack.isEmpty() && itemId.isBlank()) stack = LobbyUi.previewStack("", "tacz:modern_kinetic_gun");
                if (!stack.isEmpty() && (tag == null || !tag.contains("GunId", Tag.TAG_STRING))) {
                    stack.getOrCreateTag().putString("GunId", gun.toString());
                }
                name = gunDisplayName(gun, stack, component);
                String key = (resupply ? "resupply:" : "inventory:") + index;
                var row = new LobbyQueryPacket.Row(key, name, gun.toString());
                guns.add(row);
                kitGunStacks.put(key, stack);
                action = () -> openEquipment(row, false);
            }
            String amount = "×" + field(item, "count");
            if (resupply && item.has("max")) amount += " / " + field(item, "max");
            if (resupply && item.has("ammoCost")) amount += "  ·  " + field(item, "ammoCost") + " 点";
            view.addChild(LobbyUi.itemRow(0, y, w, 22, name, amount, gun == null ? "" : "武器数据 ›", stack, action));
            y += 24;
        }
        return y;
    }

    private void openEquipment(LobbyQueryPacket.Row row, boolean vehicle) {
        if (vehicle) {
            if (page.equals("vehicle") && row.key().equals(equipmentSelection)) return;
            equipmentSelection = row.key();
            detailName = translated(row.title());
            open("vehicle", row.key());
            return;
        }
        if (page.equals("weapon") && row.key().equals(selectedGunRow)) return;
        if (!page.equals("weapon")) {
            weaponVariant = activeVariant;
            weaponVariantOffset = variantOffset;
            resetScroll("guns");
        }
        selectedGunRow = row.key();
        equipmentSelection = row.subtitle();
        weaponStack = kitGunStacks.getOrDefault(selectedGunRow, ItemStack.EMPTY);
        detailName = row.title();
        open("weapon", equipmentSelection);
    }

    private ItemStack currentGunStack() {
        return weaponStack;
    }
```

## 3. 在 GUI 中调用 TaCZ 的 3D 渲染路径

普通物品栏绘制使用 `GUI` 上下文，TaCZ 会返回枪槽贴图。预览使用 `FIXED` 上下文调用原版 `ItemRenderer.renderStatic`，并在绘制前调用 TaCZ 的 `RenderDistance.markGuiRenderTimestamp()`，沿用枪械工作台使用的 GUI 渲染路径。传给 `renderStatic` 的栈就是上一步选中的物品栈，TaCZ 自己负责渲染配件，Espetro 无需硬编码配件挂点。

`TimelessAPI.getGunDisplay(ItemStack)` 同样使用这个栈查找显示资源，因此栈提供的外观信息能够参与解析。找到模型后，按模型横向尺寸估算取景宽度，并给手枪使用单独的适配系数。若没有可用的职业物品栈，预览器从 Forge 物品注册表构造带 `GunId` 的基础枪械栈，TaCZ 再按枪包应用默认外观和内置配件。

绘制前先提交积压的 GUI 图元，再按预览矩形裁剪。模型矩阵继承 GUI 当前矩阵，使模型跟随菜单的位置调整。随后把模型移到视口中心，翻转 Y 轴适配 GUI 坐标系，叠加俯仰和偏航，最后在矩阵恢复前提交渲染缓冲。通过 `finally` 恢复光照、矩阵和裁剪。视口内使用 `FULL_BRIGHT`，让游戏世界的亮度变化不影响枪械展示。

TaCZ 的客户端类和方法通过反射绑定。缺少 TaCZ、接口不匹配或解析不到模型时，`render` 返回 `false`。实际绘制抛出异常时，预览器记录失败模型与物品栈副本，同一组合随后直接回退，避免每帧反复触发异常。同枪型切换配件时仍可以尝试绘制新栈。

### LobbyGunPreview.java（完整类）


```java
package org.espetro.client.gui;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.logging.LogUtils;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec2;
import net.minecraftforge.registries.ForgeRegistries;
import org.slf4j.Logger;

import java.lang.reflect.Method;
import java.util.Objects;
import java.util.Optional;

/** Renders the gun and its installed attachments through TaCZ's gunsmith renderer path. */
final class LobbyGunPreview {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ResourceLocation GUN_ITEM = ResourceLocation.fromNamespaceAndPath("tacz", "modern_kinetic_gun");
    private static final float DEFAULT_YAW = -14f;
    private static final float DEFAULT_PITCH = 12f;

    private ResourceLocation selectedId;
    private ItemStack baseGun = ItemStack.EMPTY;
    private Object framedModel;
    private float modelSpan = 3.2f;
    private Object failedModel;
    private ItemStack failedStack = ItemStack.EMPTY;
    private float yaw = DEFAULT_YAW;
    private float pitch = DEFAULT_PITCH;
    private float zoom = 1;

    void reset() {
        yaw = DEFAULT_YAW;
        pitch = DEFAULT_PITCH;
        zoom = 1;
    }

    void rotate(double dx, double dy) {
        yaw = (float) ((yaw + dx * .8) % 360);
        pitch = Math.max(-75, Math.min(75, pitch + (float) dy * .8f));
    }

    void zoom(double wheelAmount) {
        zoom = (float) Math.max(.45, Math.min(2.8, zoom * Math.pow(1.18, wheelAmount)));
    }

    /** Returns false when the client cannot display this gun, allowing a flat-icon fallback. */
    boolean render(GuiGraphics gui, String gunId, ItemStack stack, int x, int y, int w, int h, float shiftX) {
        if (w < 20 || h < 20 || gunId == null) return false;
        ResourceLocation id = ResourceLocation.tryParse(gunId);
        TaczApi api = TaczApi.INSTANCE;
        if (id == null || api == null) return false;
        if (!Objects.equals(selectedId, id)) {
            selectedId = id;
            baseGun = ItemStack.EMPTY;
            framedModel = null;
            failedModel = null;
            failedStack = ItemStack.EMPTY;
            reset();
        }
        ItemStack preview = stack;
        if (stack == null || stack.isEmpty() || stack.getTag() == null
            || !id.equals(ResourceLocation.tryParse(stack.getTag().getString("GunId")))) {
            if (baseGun.isEmpty()) {
                var item = ForgeRegistries.ITEMS.getValue(GUN_ITEM);
                baseGun = item == null ? ItemStack.EMPTY : new ItemStack(item);
                if (!baseGun.isEmpty()) baseGun.getOrCreateTag().putString("GunId", id.toString());
            }
            preview = baseGun;
        }
        if (preview.isEmpty()) return false;

        Object model;
        try {
            Object display = ((Optional<?>) api.display.invoke(null, preview)).orElse(null);
            model = display == null ? null : api.model.invoke(display);
            if (model == null || (model == failedModel && ItemStack.matches(preview, failedStack))) return false;
            if (model != framedModel) {
                modelSpan = estimateSpan(api, id, model);
                framedModel = model;
            }
            api.markGui.invoke(null);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return false;
        }

        float scale = Math.min((w - 12) / modelSpan, (h - 10) / 1.55f) * zoom;
        try {
            draw(gui, preview, x, y, w, h, scale, shiftX);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            failedModel = model;
            failedStack = preview.copy();
            LOGGER.debug("Cannot render TaCZ gun preview for {}", id, failure);
            return false;
        }
    }

    private void draw(GuiGraphics gui, ItemStack stack, int x, int y, int w, int h, float scale, float shiftX) {
        var client = Minecraft.getInstance();
        gui.flush();
        gui.enableScissor(x, y, x + w, y + h);
        PoseStack view = RenderSystem.getModelViewStack();
        view.pushPose();
        try {
            view.mulPoseMatrix(gui.pose().last().pose());
            float depth = Math.min(4000, Math.max(w, h) * 1.4f + 80);
            view.translate(x + w * .5f + shiftX, y + h * .5f, depth);
            view.last().pose().scale(scale, -scale, scale);
            view.mulPose(Axis.XP.rotationDegrees(pitch));
            view.mulPose(Axis.YP.rotationDegrees(yaw));
            RenderSystem.applyModelViewMatrix();
            Lighting.setupForFlatItems();

            var buffers = client.renderBuffers().bufferSource();
            // In TaCZ, GUI selects the flat slot texture and FIXED selects the full gun geometry.
            client.getItemRenderer().renderStatic(stack, ItemDisplayContext.FIXED, LightTexture.FULL_BRIGHT,
                OverlayTexture.NO_OVERLAY, new PoseStack(), buffers, client.level, 0);
            buffers.endBatch();
        } finally {
            Lighting.setupFor3DItems();
            view.popPose();
            RenderSystem.applyModelViewMatrix();
            gui.disableScissor();
        }
    }

    private static float estimateSpan(TaczApi api, ResourceLocation id, Object model) throws ReflectiveOperationException {
        Vec2 bounds = (Vec2) api.modelSize.invoke(model);
        Object index = ((Optional<?>) api.index.invoke(null, id)).orElse(null);
        boolean pistol = index != null && "pistol".equals(api.gunType.invoke(index));
        if (bounds == null || !Float.isFinite(bounds.x) || bounds.x <= 0) return pistol ? 1.25f : 3.2f;
        return pistol ? Math.max(.82f, bounds.x * .56f) : Math.max(1.7f, bounds.x * 1.31f);
    }

    private record TaczApi(Method display, Method model, Method modelSize, Method markGui, Method index, Method gunType) {
        private static final TaczApi INSTANCE = load();

        private static TaczApi load() {
            try {
                Class<?> api = Class.forName("com.tacz.guns.api.TimelessAPI");
                Class<?> display = Class.forName("com.tacz.guns.client.resource.GunDisplayInstance");
                Class<?> model = Class.forName("com.tacz.guns.client.model.BedrockGunModel");
                Class<?> renderDistance = Class.forName("com.tacz.guns.util.RenderDistance");
                Class<?> index = Class.forName("com.tacz.guns.client.resource.index.ClientGunIndex");
                return new TaczApi(api.getMethod("getGunDisplay", ItemStack.class), display.getMethod("getGunModel"),
                    model.getMethod("getSize"), renderDistance.getMethod("markGuiRenderTimestamp"),
                    api.getMethod("getClientGunIndex", ResourceLocation.class), index.getMethod("getType"));
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                return null;
            }
        }
    }
}
```

## 4. 主城页面接入、交互和回退

`LobbyScreen.drawWeaponPanels` 把当前枪型、完整栈和视口矩形一起传给预览器。简略页占据整个详情视口，数据窗展开时把模型稍向左移。详细页为模型与曲线分别留出区域。模型绘制之后仅清理视口内的深度缓冲，让浮在模型上面的普通 2D 控件正确盖住模型颜色。

左键在可操作的模型区域按下后进入拖拽，移动量转换为偏航和俯仰。松开结束拖拽。滚轮每单位使缩放乘以 `1.18`，倍率限制在 0.45–2.8，俯仰限制在 ±75°。浮动数据窗和按钮区域优先处理自身交互。切换装备时恢复初始取景。3D 绘制不可用时，详情页按原始长宽比绘制 TaCZ HUD 或武器槽贴图，并显示“3D 模型不可用”。

### LobbyScreen.java


```java
    private boolean modelHit(double x, double y) {
        return modelArea.contains(x, y) && !statsArea.contains(x, y)
            && !statsToggle.contains(x, y) && !boxesToggle.contains(x, y) && !collisionToggle.contains(x, y);
    }

    /** In compact mode the data panel floats over the right edge of the viewport, so nudge the model left. */
    private static float compactModelShift(int panelWidth) {
        return panelWidth <= 0 ? 0f : -Math.min(96f, Math.max(24f, panelWidth * .42f));
    }

    /** Leave the rendered colour intact but let ordinary 2D controls paint above near model geometry. */
    private static void finishModelDrawing(GuiGraphics gui, PreviewRect v) {
        gui.flush();
        gui.enableScissor(v.x, v.y, v.x + v.w, v.y + v.h);
        try {
            com.mojang.blaze3d.systems.RenderSystem.depthMask(true);
            com.mojang.blaze3d.systems.RenderSystem.clear(org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        } finally {
            gui.disableScissor();
        }
    }

    private void drawWeaponPanels(GuiGraphics gui, int mouseX, int mouseY) {
        JsonObject data = value(JsonObject.class);
        var v = modelArea;
        if (data == null || v.w <= 0 || v.h <= 0) return;
        gui.fill(v.x, v.y, v.x + v.w, v.y + v.h, UiTheme.SUNKEN);
        float shift = weaponCompact && showWeaponStats ? compactModelShift(statsArea.w) : 0f;
        boolean rendered = gunPreview.render(gui, request.key(), currentGunStack(), v.x, v.y, v.w, v.h, shift);
        finishModelDrawing(gui, v);
        if (!rendered) drawGunFallback(gui, v);
        String hint = rendered ? "左键拖动旋转 · 滚轮缩放" : "3D 模型不可用";
        gui.drawString(font, font.plainSubstrByWidth(hint, Math.max(0, v.w - 12)), v.x + 6, v.y + v.h - 13,
            UiTheme.TEXT_SECOND, false);
        if (weaponCompact) return;
        int chartX = v.x + v.w + 6, chartW = width - 12 - chartX;
        int chartH = (WEAPON_BAND_H - 4) / 2;
        drawWeaponChart(gui, data, chartX, v.y, chartW, chartH, false, mouseX, mouseY);
        drawWeaponChart(gui, data, chartX, v.y + chartH + 4, chartW, chartH, true, mouseX, mouseY);
    }

    private void drawGunFallback(GuiGraphics gui, PreviewRect v) {
        if (gunIcon != null) {
            int[] size = textureSize(gunIcon);
            float fit = Math.min((v.w - 14f) / Math.max(1, size[0]), (v.h - 26f) / Math.max(1, size[1]));
            int dw = Math.max(1, Math.round(size[0] * fit)), dh = Math.max(1, Math.round(size[1] * fit));
            gui.blit(gunIcon, v.x + (v.w - dw) / 2, v.y + (v.h - dh) / 2, dw, dh,
                0f, 0f, size[0], size[1], size[0], size[1]);
        }
    }
```

## 5. 复现和核对

- 从职业的初始装备进入一把带外装瞄具的武器，旋转模型确认瞄具与枪身一起移动。再进入同枪型的另一职业变体，检查模型装上该变体对应的配件。
- 把滚轮滚至缩放上下限，检查模型超出边界的部分被裁剪。展开数据窗后，在窗内滚动参数，在模型区滚动缩放。
- 排查配件缺失时，依次检查职业配置里的附件 NBT、响应是否带 `stack`、客户端解析出的附件 NBT、TaCZ 是否载入对应枪包和配件包，以及预览调用是否使用 `FIXED`。
