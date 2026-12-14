package org.espetro.compat.create;

import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.espetro.Espetro;
import org.esradial.es.util.WeightedLruCache;

import javax.annotation.Nullable;
import java.io.ByteArrayInputStream;

/**
 * 内存态 Create 蓝图模板缓存（零 Create 类引用，零磁盘文件 IO）。
 *
 * <p>服务端与客户端均将已清洗的 Gzip 压缩 Structure NBT 按哈希缓存在
 * {@link WeightedLruCache}（上限 16MB）中；Create 的 {@code SchematicItem.loadSchematic}
 * 遇到受控工事蓝图时，由 Mixin 拦截并直接从本缓存构造 {@link StructureTemplate}，
 * 彻底免除 Create 原生读写 {@code schematics/*.nbt} 磁盘目录的依赖与安全风险。</p>
 */
public final class CreateBlueprintTemplateCache {

    private static final long MAX_CACHE_BYTES = 16L * 1024L * 1024L;

    private static final WeightedLruCache<String, byte[]> CACHE =
        new WeightedLruCache<>(MAX_CACHE_BYTES);

    private CreateBlueprintTemplateCache() {
    }

    /** 写入一条 Gzip 压缩的清洗后 Structure NBT 字节数组。 */
    public static void putCompressed(String hash, byte[] compressedNbt) {
        if (hash == null || hash.isBlank() || compressedNbt == null || compressedNbt.length == 0) {
            return;
        }
        byte[] copy = compressedNbt.clone();
        CACHE.put(hash, copy, Math.max(1L, copy.length));
    }

    /** 检查是否已缓存指定哈希的蓝图数据。 */
    public static boolean contains(@Nullable String hash) {
        return hash != null && !hash.isBlank() && CACHE.get(hash) != null;
    }

    /** 从内存缓存解压并构造 Minecraft {@link StructureTemplate}；未命中或解析失败时返回 null。 */
    @Nullable
    public static StructureTemplate loadTemplate(@Nullable Level level, @Nullable String hash) {
        if (level == null || hash == null || hash.isBlank()) {
            return null;
        }
        byte[] gz = CACHE.get(hash);
        if (gz == null || gz.length == 0) {
            return null;
        }
        try (ByteArrayInputStream in = new ByteArrayInputStream(gz)) {
            CompoundTag tag = NbtIo.readCompressed(in);
            StructureTemplate template = new StructureTemplate();
            template.load(level.holderLookup(Registries.BLOCK), tag);
            return template;
        } catch (Exception e) {
            Espetro.LOGGER.warn("从内存缓存加载工事蓝图模板失败 hash={}: {}", hash, e.getMessage());
            return null;
        }
    }

    /** 登出或热重载时清空缓存。 */
    public static void clear() {
        CACHE.clear();
    }
}
