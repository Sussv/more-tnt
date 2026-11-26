# GiantTNT

适用于 Minecraft 1.21.11 的 Paper 插件。巨型 TNT 使用原版方块和点燃后的原版实体。默认爆炸强度为 16，原版 TNT 强度为 4。

## 安装与使用

把 `target/giant-tnt-1.1.1.jar` 放进服务器的 `plugins` 目录，移出旧版 GiantTNT JAR 后启动服务器。旧版的配置、物品和已放置的巨型 TNT 可继续使用。

客户端加载 `target/giant-tnt-resource-pack-1.1.0.zip` 就能看到巨型 TNT 的新外观。可以把 ZIP 放进 Minecraft 的 `resourcepacks` 目录启用，也可以把包内的 `assets/gianttnt` 合入服务器现有的资源包。使用 Minecraft 1.21.11 对应版本 Jade 的玩家看向放置的巨型 TNT 时，提示会读取显示物品的名称「巨型 TNT」。

| 指令 | 用途 | 权限 |
| --- | --- | --- |
| `/gianttnt give` | 给自己 1 个巨型 TNT | `gianttnt.give` |
| `/gianttnt give Steve 8` | 给在线玩家 Steve 8 个巨型 TNT | `gianttnt.give` |
| `/gianttnt reload` | 重新读取配置 | `gianttnt.reload` |

两项权限默认授予管理员。获得物品后，像普通 TNT 一样放置、移动和点燃。正常挖下未点燃的巨型 TNT 会掉落带原有标记的巨型 TNT，可捡回再次放置。发射器也可以直接发射巨型 TNT。

资源包也用于物品栏和掉落物。已带巨型 TNT 标记的旧物品会在玩家上线或进入物品栏时补上模型。点燃后，显示实体会随 TNT 方块移除，原版点燃实体照常闪烁、移动和爆炸。

配置位于服务器的 `plugins/GiantTNT/config.yml`。

```yaml
explosion-power: 16.0
```

支持 `0` 到 `128`。重载后，新点燃的巨型 TNT 会使用更新后的值。数值代表爆炸强度，炸坑大小取决于地形和方块抗爆性。方块标记保存在所在区块，原版 `/clone` 等只复制方块状态的操作会复制成普通 TNT。

## 构建

需要 JDK 21 或更新版本和 Maven。进入本目录运行 `mvn package`，插件位于 `target/giant-tnt-1.1.1.jar`。资源包源文件在 `resource-pack`，打包时将其中的 `pack.mcmeta` 和 `assets` 放在 ZIP 根目录。
