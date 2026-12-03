# DragonRise ReForge 专用服务端启动崩溃（SantanaEntity 引用客户端音效类）

- 日期：2026-12-02 22:22
- 影响包：`dragonrise_reforge-1.5.1-lab-20261202.jar`（151,481,284 B）
- 结论：**mod 的 common 实体类 `SantanaEntity` 里有一个字段的类型是 client 包里的类，导致专用服务端加载该实体时被 `RuntimeDistCleaner` 拒绝，整个 mod 加载失败，服务器无法启动。**
- 旧包 `dragonrise_reforge-1.5.1-20261122.jar`（144,349,748 B）没有这个字段，所以之前一直正常。

---

## 1. 现象

服务器启动到 Forge 的 `CONSTRUCT` 阶段直接失败，进程退出：

```
[main/FATAL] [net.minecraftforge.fml.ModLoader/LOADING]: Failed to complete lifecycle event CONSTRUCT, 1 errors found
[main/ERROR] [net.minecraft.server.Main/FATAL]: Failed to start the minecraft server
net.minecraftforge.fml.LoadingFailedException: Loading errors encountered: [
    DragonRise:Reforge (dragonrise_reforge) has failed to load correctly
    java.lang.BootstrapMethodError: java.lang.RuntimeException:
        Attempted to load class net/minecraft/client/resources/sounds/SoundInstance for invalid dist DEDICATED_SERVER
]
```

崩溃报告：`crash-reports/crash-2026-12-02_22.22.35-fml.txt`

完整栈（节选）：

```
[modloading-worker-0/ERROR] [RuntimeDistCleaner/DISTXFORM]:
    Attempted to load class net/minecraft/client/resources/sounds/SoundInstance for invalid dist DEDICATED_SERVER
[modloading-worker-0/ERROR] [FMLModContainer/LOADING]:
    Failed to create mod instance. ModID: dragonrise_reforge, class com.redabysslucia.dragonrise_reforge.Dragonrise_reforge
java.lang.BootstrapMethodError: java.lang.RuntimeException:
    Attempted to load class net/minecraft/client/resources/sounds/SoundInstance for invalid dist DEDICATED_SERVER
    at com.redabysslucia.dragonrise_reforge.init.ModEntities.<clinit>(ModEntities.java:235)
    at com.redabysslucia.dragonrise_reforge.Dragonrise_reforge.<init>(Dragonrise_reforge.java:38)
```

`ModEntities.java:235` 就是 `SANTANA` 的注册：

```java
public static final RegistryObject<EntityType<SantanaEntity>> SANTANA = register("santana",
        EntityType.Builder.of(SantanaEntity::new, MobCategory.MISC)
                .setTrackingRange(512)
                ...
);
```

`EntityType.Builder.of(SantanaEntity::new, ...)` 会把 `SantanaEntity` 这个类加载进来，加载过程中解析到它的字段类型，而那个字段类型是客户端专属类，于是 `RuntimeDistCleaner` 直接抛错。

---

## 2. 根因（精确到字段）

`javap -p` 看新包的 `SantanaEntity`，只有一个可疑成员：

```java
private com.redabysslucia.dragonrise_reforge.client.sound.SantanaLoopSoundInstance dr$loopSound;
```

而 `client/sound/SantanaLoopSoundInstance` 继承原版 `net.minecraft.client.resources.sounds.SoundInstance`（客户端专属类，服务端 jar 里被 Forge 剔除）。

也就是说：**一个 common 包（`entities`）里的实体类，字段类型写成了 client 包里的类**。只要服务端加载该实体类，这个类型就会被解析，进而去加载 `SoundInstance` → 被 `RuntimeDistCleaner` 拒绝 → `ModEntities.<clinit>` 抛 `BootstrapMethodError` → mod 构造失败 → 服务器不启动。

### 为什么只有服务端炸

客户端 jar 里有 `SoundInstance`（客户端类没有被剔除），所以客户端一切正常；只有专用服务端会触发 `invalid dist DEDICATED_SERVER`。表现就是“客户端能进、服务端起不来”。

### jar 对比证据

扫两个 jar 的 class 常量池（匹配 `net/minecraft/client/resources/sounds/SoundInstance`）：

| jar | 引用该类的类总数 | 其中在 `entities/` 包 |
|---|---|---|
| `dragonrise_reforge-1.5.1-20261122.jar` | 7 | **0** |
| `dragonrise_reforge-1.5.1-lab-20261202.jar` | 9 | **1**（`entities/SantanaEntity.class`） |

新包新增的 2 个引用里，只有 `SantanaEntity` 落在 common 包；其余都是 `client/` 下，安全：

```
com/redabysslucia/dragonrise_reforge/client/R6DroneClientHandler.class
com/redabysslucia/dragonrise_reforge/client/UniformMovementSoundHandler.class
com/redabysslucia/dragonrise_reforge/client/UniformMovementSoundHandler$Wearer.class
com/redabysslucia/dragonrise_reforge/client/sound/M3A3RackSoundInstance.class
com/redabysslucia/dragonrise_reforge/client/sound/SantanaLoopSoundInstance.class
com/redabysslucia/dragonrise_reforge/client/sound/SquadEngineSounds$EngineAudio.class
com/redabysslucia/dragonrise_reforge/client/sound/SquadEngineSounds$LayerSound.class
com/redabysslucia/dragonrise_reforge/client/sound/SquadEngineSounds$RotorTransitionSound.class
com/redabysslucia/dragonrise_reforge/entities/SantanaEntity.class      ← 唯一的 common 泄漏
```

---

## 3. 修法

### 推荐：把循环音效状态挪到 client 侧持有

`SantanaEntity` 里删掉 `dr$loopSound` 字段，新建 `client/SantanaSoundState`（纯客户端类）：

```java
package com.redabysslucia.dragonrise_reforge.client;

import com.redabysslucia.dragonrise_reforge.client.sound.SantanaLoopSoundInstance;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@OnlyIn(Dist.CLIENT)
public final class SantanaSoundState {
    private static final Map<UUID, SantanaLoopSoundInstance> LOOPS = new HashMap<>();

    public static SantanaLoopSoundInstance get(UUID id) { return LOOPS.get(id); }
    public static void put(UUID id, SantanaLoopSoundInstance sound) { LOOPS.put(id, sound); }
    public static void remove(UUID id) { LOOPS.remove(id); }
}
```

原先 `SantanaEntity` 里读写该字段的地方，改成：

- 实体的 `tick()` 里需要判断“音效是否在播”这类逻辑 → 用一个 **common 类型** 的布尔/NBT 标记（如 `boolean clientSoundActive`，仅客户端写、服务端永远 false），或干脆把判断整体搬进客户端 handler；
- 客户端 handler 里通过 `SantanaSoundState` 建/停 `SantanaLoopSoundInstance`。

关键是：**`SantanaEntity`（common）的字段、方法签名、泛型参数里都不能出现任何 `net.minecraft.client.*` 或 `client/sound/*` 类型。**

### 已有先例可直接照抄

同一个 mod 里 `R6DroneClientHandler`、`UniformMovementSoundHandler` 就是纯 client 包的做法，Santana 的循环音效照这个模式搬即可。

### 不要这样做（都会继续崩）

- 把字段类型改成 `Object`：字段本身没事了，但客户端那边的强转点在 common 类的方法里，仍会把类型留在常量池；
- 给字段加 `@OnlyIn(Dist.CLIENT)`：注解不改变字段描述符，服务端加载类时照样解析；
- 在 `SantanaEntity` 里保留 `import` 但不使用：编译后常量池可能仍留引用，取决于优化，不可靠。

---

## 4. 改完怎么自检（30 秒）

出包前在本地跑这个脚本，`entities 0` 才算安全：

```python
import zipfile

needle = b'net/minecraft/client/resources/sounds/SoundInstance'
jar = r'…\dragonrise_reforge-1.5.1-xxx.jar'
with zipfile.ZipFile(jar) as z:
    hits = [n for n in z.namelist() if n.endswith('.class') and needle in z.read(n)]
    entity_hits = [n for n in hits if '/entities/' in n]
print('total', len(hits), 'entities', len(entity_hits))
for n in entity_hits:
    print('   ', n)
```

更通用的检查（把所有 `net/minecraft/client/` 引用都列出来，排除 `client/` 包自己的类）：

```python
import zipfile

jar = r'…\dragonrise_reforge-1.5.1-xxx.jar'
with zipfile.ZipFile(jar) as z:
    bad = []
    for n in z.namelist():
        if not n.endswith('.class') or '/client/' in n:
            continue
        data = z.read(n)
        if b'net/minecraft/client/' in data:
            bad.append(n)
print('\n'.join(bad) or 'clean')
```

`javap` 单类复查：

```powershell
javap -p -classpath <jar> com.redabysslucia.dragonrise_reforge.entities.SantanaEntity | Select-String Sound
# 期望：无输出
```

## 5. 服务端恢复后的验收

```powershell
node build\tmp\pf2.mjs status                 # status=3
node build\tmp\pf2.mjs read logs/latest.log build\tmp\latest.log
```

日志里应出现（缺一不可）：

```
Done (…s)!
战场地图启动准备: status=READY prepared=4 warnings=0 error=null
[载具注册表] 已加载 50 条（校验失败 0）
EsFactions 已冻结: 20 个编制, 288 个职业
```

若仍看到 `DragonRise:Reforge (dragonrise_reforge) has failed to load correctly`，说明还有别的 client 类型泄漏，回到第 4 节跑全量扫描。
