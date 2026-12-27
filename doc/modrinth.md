# Summary

## 繁體中文

為 Paper 26.3 / 26.4 / 26.4.1 打造的擬真 AI 隨從插件，支援玩家皮膚、3D A* 尋路、多隨從協作建築與挖掘、藍圖 (.litematic) 與 Discord 整合、護衛戰鬥與背包共用。

## English

A realistic AI companion plugin for Paper 26.3 / 26.4 / 26.4.1 featuring player skins, 3D A* pathfinding, co-op building and mining, .litematic & Discord blueprints, combat guarding, and shared inventories.

---

# 繁體中文介紹

## avillager（聰明的村名）

**avillager（聰明的村名）** 是一款專為 **Paper `26.3` / `26.4` / `26.4.1`（Java 25）** 打造的多版本擬真 AI 隨從插件。你可以召喚擁有真實玩家皮膚或經典村民外觀的專屬隨從，透過 GUI 面板與指令指派跟隨護衛、撿取掉落物、選區挖掘、參數化蓋房以及 `.litematic` 藍圖協作施工。

### 核心特色

- **真實玩家皮膚與雙外觀模式**：預設以 `Mannequin` 實體呈現，自動套用召喚者玩家皮膚，支援 `/avillager skin <玩家名稱|reset>` 自由更換，並保留經典村民（`villager`）外觀選項。
- **3D A* 尋路與擬真移動**：參考 Baritone 的 3D A* 尋路演算法，支援步行、斜走、攀爬、下階、搭橋與墊柱；施工期間會自動墊腳與防摔保護，任務完成或停止後依序回收暫時方塊並還原原貌。
- **視線判斷與暫時障礙移除**：如同真實玩家一樣以視角與距離判定放置／挖掘目標；視線受阻時可暫時挖開非目標方塊，完成動作後自動放回原位。
- **多建築專案持久化與協作施工**：
  - 建築進度獨立保存在玩家名下，不會因隨從死亡或收回而遺失。
  - 支援多專案並存與各自固定起點，完成後保留專案記錄直到手動移除。
  - 內建完工完整性驗證與自動補洞機制，避免視線死角造成牆面或屋頂缺漏。
  - 多隻隨從協作建造時會自動保持水平距離分散施工，不擠在同一處。
- **協作選區挖掘與智慧工具選擇**：
  - 支援腳下、視線方塊（`h`）與相對座標（`~`）設定 `pos1` / `pos2` 選區。
  - 由上往下順序挖掘，支援多隨從協作大量派出（`+1` / `+3` / `+5` / `+10` / 全部加入）。
  - 自動挑選背包中最適合的工具（綜合材質等級、效率與耐久附魔），並支援耐久保護門檻與掉落物自動回收。
- **三段式背包模式與多隨從管理**：
  - 支援 `shared`（預設共用背包池）、`player`（直接與玩家本體背包同步）與 `independent`（每隻隨從獨立 27 格背包）。
  - 每隻隨從自動編號（`#1`、`#2`…）並可自訂名稱，所有指令尾端支援 `@編號` 或 `@名稱` 直接指定目標。
- **護衛戰鬥與死亡重生續作**：
  - 跟隨模式自動反擊攻擊擁有者的玩家與敵對生物，並自動裝備背包中的最佳武器（劍、斧、三叉戟、重錘）套用附魔與耐久扣除。
  - 死亡掉落預設繼承世界 `keepInventory` 遊戲規則，支援死亡後於玩家附近自動重生並步行返回死亡地點繼續原本任務。
- **Discord 藍圖整合與 AI 提示詞匯出**：
  - 支援 `/avillager dc upload` 與 `/avillager dc fetch` 上傳或讀取 Discord 頻道訊息、文字藍圖與二進位 `.litematic` 檔案。
  - 提供 `/avillager prompt` 一鍵複製含座標、選區與背包摘要的 AI 提示詞，並支援 `/avillager run` 直接執行 AI 短指令。
- **完整 GUI 操作介面**：提供控制面板、建築管理面板、多專案管理頁、選區與協作挖掘子頁面、協作大量派出面板與 27 格虛擬背包介面。
- **領地保護與記錄相容**：軟相依掛鉤 `CoreProtect`（以 `#avillager:<玩家名>` 記錄所有放置與破壞）、`WorldGuard`、`Residence` 與可選 Bukkit 權限事件檢查。
- **自動化維運與多語言**：內建 `zh_TW`（繁體中文）與 `en_US`（英文）語言檔，`config.yml` 與語言檔更新時自動補齊新鍵值並保留原有設定；內建 GitHub Releases 自動更新器，支援切換 `release` / `prerelease` / `all` 通道。

### 常用指令

主指令 `/avillager`（別名 `/abot`）：

| 指令 | 說明 |
| :--- | :--- |
| `/avillager summon` | 召喚隨從 |
| `/avillager gui` | 開啟主控制面板 |
| `/avillager build` | 開啟建築管理面板（含無隨從時預設起點） |
| `/avillager inv` | 開啟虛擬背包 |
| `/avillager list` / `select` / `rename` | 查看清單、切換控制目標與重新命名 |
| `/avillager follow` / `pickup` / `stop` / `resume` | 跟隨護衛、撿掉落物、停止與繼續任務 |
| `/avillager pos1` / `pos2` `[h\|x y z]` | 設定選區端點 |
| `/avillager mine [方塊]` / `fill <方塊>` | 選區挖掘與方塊填充 |
| `/avillager house [樣式] [寬] [深] [高] [屋頂] [材質]` | 建造參數化房屋範本 |
| `/avillager dc <upload\|fetch>` | 上傳或從 Discord 讀取藍圖／`.litematic` |
| `/avillager prompt` / `run <指令>` | 複製 AI 提示詞或執行短指令 |
| `/avillager skin <玩家名\|reset>` | 更換隨從皮膚 |
| `/avillager invmode <shared\|player\|independent>` | 切換背包模式 |
| `/avillager dismiss [編號\|名稱\|all]` | 收回指定或全部隨從 |
| `/avillager mode <survival\|creative>` | 切換生存／創造模式（管理員） |
| `/avillager update <check\|install\|channel>` | 檢查或安裝 GitHub 更新（管理員） |
| `/avillager reload` | 重新載入並自動補齊設定與語言檔（管理員） |

### 安裝需求

- **伺服器核心**：Paper `26.3`、`26.4` 或 `26.4.1`（請下載對應 Minecraft 版本的獨立 `.jar`）
- **Java 版本**：Java 25
- **選用相依插件**：`CoreProtect`、`WorldGuard`、`Residence`

### 授權條款

本專案採用 GNU General Public License v3.0（GPL-3.0）授權。

---

# English Description

## avillager

**avillager** is a multi-version realistic AI companion plugin built for **Paper `26.3` / `26.4` / `26.4.1` (Java 25)**. Summon customizable companions with real player skins or classic villager appearances, and command them through intuitive GUIs and commands to guard you, collect drops, mine regions, build parametric houses, and collaborate on `.litematic` blueprints.

### Key Features

- **Player Skins & Dual Entity Modes**: Defaults to `Mannequin` entities that mirror the summoner's player skin. Change skins anytime with `/avillager skin <player|reset>`, or switch back to classic `villager` companions in the config.
- **3D A* Pathfinding & Realistic Movement**: Powered by a Baritone-inspired 3D A* pathfinder supporting walking, diagonal steps, ascending, descending, bridging, and pillaring. Companions place temporary scaffolds and prevent falls at high altitudes, then automatically clean up and restore original blocks in LIFO order when done.
- **Line-of-Sight Interaction & Obstacle Handling**: Companions only place or break blocks they can realistically see and reach. Obstructing blocks are temporarily cleared and restored afterward so builds stay faithful without breaking surroundings.
- **Persistent Multi-Project Building & Co-op**:
  - Build progress is stored under the player, surviving companion death or dismissal.
  - Multiple build projects can be saved simultaneously with fixed origins until manually removed.
  - Final integrity verification automatically reopens and patches missing or mismatched blocks before announcing completion.
  - Multiple companions spread out horizontally while working on the same build instead of crowding one spot.
- **Co-op Selection Mining & Smart Tool Selection**:
  - Set `pos1` / `pos2` from your feet, looked-at block (`h`), or coordinates including relative `~` offsets.
  - Top-down region mining with bulk co-op dispatch (`+1` / `+3` / `+5` / `+10` / all active companions).
  - Automatically picks the best tool from inventory (material tier, Efficiency, Unbreaking) with durability reserve protection and automatic drop collection.
- **Three Inventory Modes & Multi-Companion Control**:
  - Choose between `shared` (default shared pool per player), `player` (directly linked to the player's own inventory), and `independent` (27-slot storage per companion).
  - Every companion receives an ID (`#1`, `#2`, ...) and optional nickname; append `@id` or `@name` to any command to target a specific companion.
- **Combat Guarding & Auto-Respawn**:
  - Automatically retaliates against hostile mobs and players attacking the owner while following.
  - Equips the best melee weapon from inventory (swords, axes, tridents, maces) with enchantment and durability support.
  - Death drops inherit the world's `keepInventory` gamerule by default; optional auto-respawn summons the companion back near you and walks it back to the death location to resume its task.
- **Discord Blueprint Integration & AI Prompts**:
  - Upload and fetch text blueprints or binary `.litematic` schematics directly from Discord with `/avillager dc upload` and `/avillager dc fetch`.
  - Generate one-click copyable AI prompts containing coordinates, selections, and inventory summaries via `/avillager prompt`, and execute compact AI commands with `/avillager run`.
- **Full GUI Suite**: Includes the main Control Panel, Build Manager, Multi-Project Manager, Selection & Mining sub-page, Bulk Co-op Dispatch panel, and 27-slot Inventory GUI.
- **Protection & Logging Compatibility**: Soft hooks for `CoreProtect` (logged as `#avillager:<player>`), `WorldGuard`, `Residence`, and optional Bukkit event checks.
- **Auto-Merging Config, Localization & Updater**: Ships with `en_US` and `zh_TW` languages. New keys in `config.yml` and language files are merged automatically without overwriting existing values. Built-in GitHub Releases updater supports `release`, `prerelease`, and `all` channels.

### Commands

Main command `/avillager` (alias `/abot`):

| Command | Description |
| :--- | :--- |
| `/avillager summon` | Summon a companion |
| `/avillager gui` | Open the main control panel |
| `/avillager build` | Open the build manager (works even before summoning) |
| `/avillager inv` | Open the virtual inventory |
| `/avillager list` / `select` / `rename` | List companions, select active target, or rename |
| `/avillager follow` / `pickup` / `stop` / `resume` | Guard follow, pickup mode, stop, and resume tasks |
| `/avillager pos1` / `pos2` `[h\|x y z]` | Set selection corners |
| `/avillager mine [block]` / `fill <block>` | Mine or fill the selected region |
| `/avillager house [style] [w] [d] [h] [roof] [mat]` | Build a parametric house blueprint |
| `/avillager dc <upload\|fetch>` | Upload or fetch blueprints / `.litematic` files via Discord |
| `/avillager prompt` / `run <command>` | Copy AI prompt or run a short command |
| `/avillager skin <player\|reset>` | Change companion skin |
| `/avillager invmode <shared\|player\|independent>` | Switch inventory mode |
| `/avillager dismiss [id\|name\|all]` | Dismiss one or all companions |
| `/avillager mode <survival\|creative>` | Toggle survival/creative mode (admin) |
| `/avillager update <check\|install\|channel>` | Check or install GitHub updates (admin) |
| `/avillager reload` | Reload and auto-merge config & language files (admin) |

### Requirements

- **Server Software**: Paper `26.3`, `26.4`, or `26.4.1` (download the matching `.jar` for your server version)
- **Java**: Java 25
- **Optional Integrations**: `CoreProtect`, `WorldGuard`, `Residence`

### License

Licensed under the GNU General Public License v3.0 (GPL-3.0).
