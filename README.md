# avillager（聰明的村名）

支援 **Paper `26.3`、`26.4`、`26.4.1`**（Java 25）的多版本 AI 村民隨從插件。

## 主要功能

- **多版本獨立打包**：為 `26.3`、`26.4`、`26.4.1` 各別產出獨立的 `.jar`（內建對應適配層與 `api-version`），請依伺服器版本下載安裝。
- **權限與持久化背包**：每位玩家預設可召喚 `1` 隻隨從，內建 `27` 格虛擬背包（僅擁有者與管理員可開啟，重啟伺服器不遺失）。
- **可受傷與護衛模式**：
  - 隨從可受到怪物與環境傷害，預設免疫擁有者誤傷，並關閉原版交易介面。
  - 死亡噴裝預設繼承世界 `keepInventory` 遊戲規則，亦可在 `config.yml` 強制指定。
  - 跟隨擁有者時自動護衛，反擊攻擊擁有者的玩家與敵對/鎖定擁有者的怪物。
- **生存 / 創造雙模式**：
  - 一般玩家隨從採生存模式，需提供工具與建材。
  - 擁有 `avillager.admin` 權限的管理員可將隨從切換為「創造模式」（預留自動掃描周圍環境、免消耗建造與破壞建築能力）。
- **控制 GUI**：右鍵隨從或使用 `/avillager gui` 開啟操作面板（跟隨、停止、背包、設選區 `pos1/pos2`、挖掘選區、切換模式、收回）。
- **選區與擬真自動挖掘（Phase 2）**：
  - 使用 `/avillager pos1`、`/avillager pos2` 或控制面板設定選區，採由上往下順序挖掘。
  - **最佳工具選擇器**：自動從 27 格背包挑選最合適的工具（鎬/斧/鏟/鋤/剪刀），綜合比較材質等級與效率附魔。
  - **耐久保護與掉落回收**：自動跳過剩餘耐久達保護門檻的工具（預設保留最後 1 點），扣耐久時套用「耐久（Unbreaking）」機率，掉落物自動收進背包（滿格則掉在地上）；創造模式隨從免消耗工具快速清理。

## 指令列表

主指令 `/avillager`，別名 `/abot`：

| 指令 | 說明 | 權限 |
| :--- | :--- | :--- |
| `/avillager summon` | 召喚你的專屬村民隨從 | `avillager.use` |
| `/avillager gui` | 開啟控制介面 | `avillager.use` |
| `/avillager inv` | 開啟 27 格專屬背包 | `avillager.use` |
| `/avillager follow` | 切換為跟隨護衛模式 | `avillager.use` |
| `/avillager stop` | 停止當前任務並待命 | `avillager.use` |
| `/avillager pos1` / `pos2` | 設定選區端點 | `avillager.use` |
| `/avillager mine [方塊]` | 挖掘選區內全部或指定方塊 | `avillager.use` |
| `/avillager dismiss` | 收回並移除隨從 | `avillager.use` |
| `/avillager mode <survival\|creative>` | 切換隨從生存／創造模式 | `avillager.admin` |
| `/avillager reload` | 重新載入 `config.yml` | `avillager.admin` |

## 建置方式

環境需求：Java 25、Apache Maven 3.9+

```bash
# 預設建置 Paper 26.3 專用 JAR
mvn -B clean package

# 依指定 MC 版本建置獨立 JAR（mc26_3 / mc26_4 / mc26_4_1）
mvn -B package -Pmc26_3 -pl avillager-plugin -am -DskipTests
mvn -B package -Pmc26_4 -pl avillager-plugin -am -DskipTests
mvn -B package -Pmc26_4_1 -pl avillager-plugin -am -DskipTests
```

產物位置：`avillager-plugin/target/`（`avillager-<版本>-mc26.3.jar`、`avillager-<版本>-mc26.4.jar`、`avillager-<版本>-mc26.4.1.jar`）。

## 更新日誌 (Changelog)

### v0.1.0（Phase 2）
- 新增 `BlockRegion` 選區模型與 `/avillager pos1`、`pos2` 選區指令（支援控制面板快捷按鈕）。
- 新增 `ToolSelector` 最佳工具選擇器（工具適配、材質等級＋效率評分、耐久保護與 Unbreaking 機率扣除）。
- 新增 `MineAction` 逐格挖掘任務（由上往下挖掘、生存擬真耗時與掉落回收進背包、創造模式快速清理、區塊未載入/擁有者離線自動暫停）。

### v0.1.0（Phase 1）
- 建立 Maven 多模組架構（`api`、`common`、`v26_3`、`v26_4`、`v26_4_1`、`plugin`）。
- 實作隨從召喚、數量上限、權限驗證、27 格持久化背包與箱子控制 GUI。
- 實作可受傷防誤傷、死亡掉落繼承世界 `keepInventory`、跟隨護衛反擊機制。
- 新增管理員創造模式隨從切換基礎。
- 新增 `.github/workflows/release.yml` 自動預發佈、多版本標記與 Modrinth 同步流程。
- 拆分各 Minecraft 版本獨立打包（`avillager-*-mc26.3.jar`、`avillager-*-mc26.4.jar`、`avillager-*-mc26.4.1.jar`），CI 與 Modrinth 改為逐版本分別發布。
