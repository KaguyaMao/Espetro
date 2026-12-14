package org.espetro.compat;

import org.esradial.es.util.MethodHandleCache;

import javax.annotation.Nullable;
import java.lang.invoke.MethodHandle;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * 可选软依赖 {@code dragonrise_reforge} 的补给站弹药配置桥接器。
 *
 * <p>通过懒加载与反射句柄缓存访问 {@code SupplyStationDataLoader / SupplyStationConfig}，
 * 避免在未安装该扩展数据包或本地缺少私有 jar 时出现编译/类加载错误。</p>
 */
public final class DragonRiseSupplyBridge {

    private static final String LOADER_CLASS = "com.redabysslucia.dragonrise_reforge.config.SupplyStationDataLoader";
    private static final String CONFIG_CLASS = "com.redabysslucia.dragonrise_reforge.config.SupplyStationConfig";
    private static final String RESUPPLY_RULE_CLASS = CONFIG_CLASS + "$ResupplyRule";
    private static final String AMMO_RULE_CLASS = CONFIG_CLASS + "$AmmoTypeRule";

    private static final MethodHandleCache CACHE = new MethodHandleCache();
    private static volatile boolean resolved;
    private static volatile boolean available;
    private static MethodHandle getConfigHandle;
    private static Method getRuleForVehicleMethod;
    private static Method getAmmoRuleMethod;
    private static Method getEffectiveBonusItemMethod;
    private static Method getEffectiveBonusItemCountMethod;
    private static Field ruleFixedAmountField;
    private static Field ammoCustomItemField;
    private static Field ammoModeField;
    private static Field ammoCustomItemCountField;
    private static Field ammoFixedAmountField;

    private DragonRiseSupplyBridge() {
    }

    public record AmmoRuleView(@Nullable String customItem, @Nullable String mode,
                               int customItemCount, int fixedAmount) {
    }

    public record VehicleRuleView(Object rawConfig, Object rawRule, int defaultFixedAmount) {
        @Nullable
        public AmmoRuleView resolveAmmoRule(String ammoKey) {
            try {
                Object ammoRule = getAmmoRuleMethod.invoke(rawConfig, rawRule, ammoKey);
                if (ammoRule == null) {
                    return null;
                }
                return new AmmoRuleView(
                    (String) ammoCustomItemField.get(ammoRule),
                    (String) ammoModeField.get(ammoRule),
                    ammoCustomItemCountField.getInt(ammoRule),
                    ammoFixedAmountField.getInt(ammoRule)
                );
            } catch (Throwable ignored) {
                return null;
            }
        }

        @Nullable
        public String bonusItem() {
            try {
                Object value = getEffectiveBonusItemMethod.invoke(rawConfig, rawRule);
                return value instanceof String s ? s : null;
            } catch (Throwable ignored) {
                return null;
            }
        }

        public int bonusItemCount() {
            try {
                Object value = getEffectiveBonusItemCountMethod.invoke(rawConfig, rawRule);
                return value instanceof Number n ? n.intValue() : 1;
            } catch (Throwable ignored) {
                return 1;
            }
        }
    }

    /** 查询指定载具实体 ID 对应的补给规则；未安装 DragonRise 或无配置时返回 {@code null}。 */
    @Nullable
    public static VehicleRuleView findRule(String vehicleEntityId) {
        if (vehicleEntityId == null || vehicleEntityId.isBlank() || !ensureResolved()) {
            return null;
        }
        try {
            Object config = getConfigHandle.invoke();
            if (config == null) {
                return null;
            }
            Object rule = getRuleForVehicleMethod.invoke(config, vehicleEntityId);
            if (rule == null) {
                return null;
            }
            int fixedAmount = ruleFixedAmountField.getInt(rule);
            return new VehicleRuleView(config, rule, fixedAmount);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean ensureResolved() {
        if (resolved) {
            return available;
        }
        synchronized (DragonRiseSupplyBridge.class) {
            if (resolved) {
                return available;
            }
            try {
                Class<?> loaderClass = Class.forName(LOADER_CLASS);
                Class<?> configClass = Class.forName(CONFIG_CLASS);
                Class<?> resupplyRuleClass = Class.forName(RESUPPLY_RULE_CLASS);
                Class<?> ammoRuleClass = Class.forName(AMMO_RULE_CLASS);

                getConfigHandle = CACHE.findMethod(LOADER_CLASS, "getConfig").orElse(null);
                getRuleForVehicleMethod = configClass.getMethod("getRuleForVehicle", String.class);
                getAmmoRuleMethod = configClass.getMethod("getAmmoRule", resupplyRuleClass, String.class);
                getEffectiveBonusItemMethod = configClass.getMethod("getEffectiveBonusItem", resupplyRuleClass);
                getEffectiveBonusItemCountMethod = configClass.getMethod("getEffectiveBonusItemCount", resupplyRuleClass);

                ruleFixedAmountField = resupplyRuleClass.getField("fixedAmount");
                ammoCustomItemField = ammoRuleClass.getField("customItem");
                ammoModeField = ammoRuleClass.getField("mode");
                ammoCustomItemCountField = ammoRuleClass.getField("customItemCount");
                ammoFixedAmountField = ammoRuleClass.getField("fixedAmount");

                available = getConfigHandle != null;
            } catch (Throwable ignored) {
                available = false;
            } finally {
                resolved = true;
            }
            return available;
        }
    }
}
