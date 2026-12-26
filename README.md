# avillager（聰明的村名）

支援 **Paper `26.3`、`26.4`、`26.4.1`**（Java 25）的多版本 AI 村民隨從插件。

## 主要功能

- **多版本架構**：單一整合版 JAR 與獨立版本適配層（`26.3`、`26.4`、`26.4.1`），啟動時自動偵測伺服器版本。
- **權限與持久化背包**：每位玩家預設可召喚 `1` 隻隨從，內建 `27` 格虛擬背包（僅擁有者與管理員可開啟，重啟伺服器不遺失）。
- **可受傷與護衛模式**：
  - 隨從可受到怪物與環境傷害，預設免疫擁有者誤傷，並關閉原版交易介面。
  - 死亡噴裝預設繼承世界 `keepInventory` 遊戲規則，亦可在 `config.yml` 強制指定。
  - 跟隨擁有者時自動護衛，反擊攻擊擁有者的玩家與敵對/鎖定擁有者的怪物。
- **生存 / 創造雙模式**：
  - 一般玩家隨從採生存模式，需提供工具與建材。
  - 擁有 `avillager.admin` 權限的管理員可將隨從切換為「創造模式」（預留自動掃描周圍環境、免消耗建造與破壞建築能力）。
- **控制 GUI**：右鍵隨從或使用 `/avillager gui` 開啟操作面板（跟隨、停止、背包、切換模式、收回）。

## 指令列表

主指令 `/avillager`，別名 `/abot`：

| 指令 | 說明 | 權限 |
| :--- | :--- | :--- |
| `/avillager summon` | 召喚你的專屬村民隨從 | `avillager.use` |
| `/avillager gui` | 開啟控制介面 | `avillager.use` |
| `/avillager inv` | 開啟 27 格專屬背包 | `avillager.use` |
| `/avillager follow` | 切換為跟隨護衛模式 | `avillager.use` |
| `/avillager stop` | 停止當前任務並待命 | `avillager.use` |
| `/avillager dismiss` | 收回並移除隨從 | `avillager.use` |
| `/avillager mode <survival\|creative>` | 切換隨從生存／創造模式 | `avillager.admin` |
| `/avillager reload` | 重新載入 `config.yml` | `avillager.admin` |

## 建置方式

環境需求：Java 25、Apache Maven 3.9+

```bash
mvn -B clean package
```

產物位置：`avillager-plugin/target/`（包含多版本統合包與各版本 JAR 命名標記於 CI Release）。

## 更新日誌 (Changelog)

### v0.1.0（Phase 1）
- 建立 Maven 多模組架構（`api`、`common`、`v26_3`、`v26_4`、`v26_4_1`、`plugin`）。
- 實作隨從召喚、數量上限、權限驗證、27 格持久化背包與箱子控制 GUI。
- 實作可受傷防誤傷、死亡掉落繼承世界 `keepInventory`、跟隨護衛反擊機制。
- 新增管理員創造模式隨從切換基礎。
- 新增 `.github/workflows/release.yml` 自動預發佈、多版本標記與 Modrinth 同步流程。
