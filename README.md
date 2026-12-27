# avillager（聰明的村名）

支援 **Paper `26.3`、`26.4`、`26.4.1`**（Java 25）的多版本 AI 村民隨從插件。

## 主要功能

- **設定檔與多語言檔自動更新**：
  - 內建 `lang/zh_TW.yml`（繁體中文，預設）與 `lang/en_US.yml`（英文），可於 `config.yml` 的 `language` 欄位切換。
  - 插件更新後首次啟動或執行 `/avillager reload` 時，自動將 `config.yml` 與語言檔中新增的鍵值（含註解）合併補齊，完整保留你原有的設定數值、自訂翻譯與額外欄位；若無缺漏則不會改寫檔案。
- **GitHub 自動更新（可選正式版／預先發布）**：
  - 自動從 GitHub Releases 抓取符合目前 Minecraft 版本（`26.3` / `26.4` / `26.4.1`）的最新 `.jar`。
  - 支援切換更新通道：`release`（正式版）、`prerelease`（預先發布）、`all`（最新不限類型）。
  - 執行更新時驗證檔案完整性（含 `plugin.yml`），直接刪除舊 `.jar` 並以新版本取代（若作業系統鎖定執行中檔案則於重啟時自動清除舊檔）。
- **多版本獨立打包**：為 `26.3`、`26.4`、`26.4.1` 各別產出獨立的 `.jar`（內建對應適配層與 `api-version`），請依伺服器版本下載安裝。
- **多隨從辨識與指令選取**：
  - 每隻隨從自動賦予編號（`#1`、`#2`…）並顯示於頭頂名稱，支援 `/avillager rename <名稱>` 自訂名稱。
  - 提供 `/avillager list` 列出所有隨從（座標、狀態、目前選中對象）、`/avillager select <編號|名稱>` 切換預設目標、`/avillager dismiss <編號|名稱|all>` 收回指定或全部隨從，且所有指令尾端皆支援加上 `@編號` 或 `@名稱` 直接指定（如 `/avillager follow @2`）。
- **三段式背包模式（預設共用背包＋與玩家共用背包）**：
  - `config.yml` 新增 `inventory-mode`（預設 `shared` 共用背包池，可改 `independent` 獨立背包，或 `player` 直接與玩家本體背包共用），亦支援玩家透過 `/avillager invmode` 或控制面板按鈕切換。
  - `shared` 模式下只有最後一隻隨從陣亡才會依死亡規則掉落共用背包；`player` 模式下隨從陣亡絕不噴出玩家本體背包。
- **權限與持久化背包**：每位玩家預設可召喚 `1` 隻隨從，內建 `27` 格虛擬背包（僅擁有者與管理員可開啟，重啟伺服器不遺失）。
- **可受傷與護衛模式**：
  - 隨從可受到怪物與環境傷害，預設免疫擁有者誤傷，並關閉原版交易介面。
  - 死亡噴裝預設繼承世界 `keepInventory` 遊戲規則，亦可在 `config.yml` 強制指定。
  - 跟隨擁有者時自動護衛，反擊攻擊擁有者的玩家與敵對/鎖定擁有者的怪物。
- **生存 / 創造雙模式**：
  - 一般玩家隨從採生存模式，需提供工具與建材。
  - 擁有 `avillager.admin` 權限的管理員可將隨從切換為「創造模式」（預留自動掃描周圍環境、免消耗建造與破壞建築能力）。
- **控制 GUI 與建築管理面板**：
  - 右鍵隨從或使用 `/avillager gui` 開啟操作面板（跟隨、撿掉落物、停止、繼續、建築管理面板、背包、設選區 `pos1/pos2`、挖掘選區、蓋房範本、複製 AI 提示詞、切換模式、收回）。
  - 使用 `/avillager build` 或控制面板按鈕開啟 **建築管理面板**；建築進度獨立保存於 `BuildJob`，切換隨從去跟隨或撿物不會覆蓋既有建築進度，可隨時查看缺料並繼續施工。
- **跨組建材切換與玩家語言缺料顯示**：
  - 生存模式建造時自動跨 27 格背包搜尋並切換同材質方塊；開著背包 GUI 也會即時同步避免不同步。
  - 缺料暫停與缺料清單改用 Adventure `Component.translatable`，依每位玩家的遊戲語言自動顯示物品名稱（非內部英文 ID）。
- **擬真移動（禁止亂傳送）與墊方塊回收**：
  - 除了跟隨擁有者外，村民不會直接傳送至目標方塊；遇到高低差或障礙時自動墊方塊移動，離開或停止任務後自動挖回並歸還背包。
- **自動吸物與撿掉落物模式**：
  - 丟物品到村民身邊會自動吸進 27 格背包（跨組堆疊）。
  - 新增 `/avillager pickup` 主動撿掉落物模式，自動搜尋周圍地面掉落物並收進背包。
- **Discord AI 藍圖上傳與讀取**：
  - 新增 `/avillager dc upload [內容]`（透過 Webhook 上傳至 Discord）與 `/avillager dc fetch [網址|訊息ID]`（讀取 Discord 頻道最新訊息/附件或指定網址的藍圖文字，支援 `BLOCK dx dy dz material` 與 `HOUSE ...` 格式）。
- **CoreProtect 記錄與領地保護權限**：
  - 軟相依掛鉤 `CoreProtect`（以 `#avillager:<玩家名>` 記錄所有方塊放置與破壞，支援 `/co i` 查詢）。
  - 軟相依掛鉤 `WorldGuard`、`Residence` 與可選的 Bukkit 破壞/放置事件模擬檢查，先驗證擁有者權限再允許隨從動作。
- **選區與擬真自動挖掘（Phase 2）**：
  - 使用 `/avillager pos1`、`/avillager pos2` 或控制面板設定選區，採由上往下順序挖掘。
  - **最佳工具選擇器**：自動從 27 格背包挑選最合適的工具（鎬/斧/鏟/鋤/剪刀），綜合比較材質等級與效率附魔。
  - **耐久保護與掉落回收**：自動跳過剩餘耐久達保護門檻的工具（預設保留最後 1 點），扣耐久時套用「耐久（Unbreaking）」機率，掉落物自動收進背包（滿格則掉在地上）；創造模式隨從免消耗工具快速清理。
- **大量填充與參數化蓋房（Phase 3）**：
  - `FillAction` 逐格消耗背包對應方塊放置（預設每 5 tick 一格），缺料時自動暫停並通知欠缺數量，補料後可輸入 `/avillager resume` 或點控制面板繼續。
  - `HouseBlueprint` 支援斜頂木屋（`cottage` / `gable`）與平頂（`flat`）參數化生成（含地板、牆面、正門與窗戶）。
- **AI 複製提示詞與短指令解析（Phase 4）**：
  - `/avillager prompt` 或控制面板按鈕會產生包含座標、選區與背包摘要的一鍵複製提示詞。
  - `/avillager run <AI短指令>` 直接解析執行 `FOLLOW`、`STOP`、`MINE`、`FILL`、`HOUSE`（並預留多行「書與筆」批次解析介面）。

## 指令列表

主指令 `/avillager`，別名 `/abot`：

| 指令 | 說明 | 權限 |
| :--- | :--- | :--- |
| `/avillager summon` | 召喚你的專屬村民隨從（自動編號 `#1`、`#2`…） | `avillager.use` |
| `/avillager list` | 列出所有隨從的編號、名稱、狀態與座標 | `avillager.use` |
| `/avillager select <編號\|名稱>` | 切換預設控制的隨從目標 | `avillager.use` |
| `/avillager rename <名稱> [@編號]` | 重新命名隨從方便辨識 | `avillager.use` |
| `/avillager invmode <shared\|player\|independent>` | 切換背包模式（共用 / 與玩家共用 / 獨立） | `avillager.use` |
| `/avillager gui` | 開啟控制介面 | `avillager.use` |
| `/avillager build` | 開啟建築管理面板 | `avillager.use` |
| `/avillager inv` | 開啟 27 格專屬背包 | `avillager.use` |
| `/avillager follow` | 切換為跟隨護衛模式（保留建築進度） | `avillager.use` |
| `/avillager pickup` | 切換為撿掉落物模式（保留建築進度） | `avillager.use` |
| `/avillager stop` | 停止當前任務並待命 | `avillager.use` |
| `/avillager resume` | 繼續已暫停的任務或保留建築 | `avillager.use` |
| `/avillager pos1` / `pos2` `[h... \| <x> <y> <z>]` | 設定選區端點（腳下／視線方塊／指定或相對座標） | `avillager.use` |
| `/avillager mine [方塊]` | 挖掘選區內全部或指定方塊 | `avillager.use` |
| `/avillager fill <方塊>` | 以背包對應方塊填充選區 | `avillager.use` |
| `/avillager house [樣式] [寬] [深] [高] [屋頂] [材質]` | 依參數建造房屋範本 | `avillager.use` |
| `/avillager prompt` | 產生可點擊複製的 AI 提示詞 | `avillager.use` |
| `/avillager dc <upload\|fetch>` | 上傳或從 Discord 讀取 AI 藍圖 | `avillager.use` |
| `/avillager run <AI短指令>` | 解析並執行 AI 回覆的短指令 | `avillager.use` |
| `/avillager dismiss [編號\|名稱\|all]` | 收回指定或全部隨從（各指令尾端可加 `@編號`） | `avillager.use` |
| `/avillager mode <survival\|creative>` | 切換隨從生存／創造模式 | `avillager.admin` |
| `/avillager update <check\|install\|channel> [release\|prerelease\|all]` | 檢查或從 GitHub 自動下載並刪除舊檔取代更新 | `avillager.admin` |
| `/avillager reload` | 重新載入並自動補齊 `config.yml` 與語言檔 | `avillager.admin` |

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

### v1.1.6
- **停用施工方塊物理更新（避免連鎖脫落死迴圈）**：`FillAction` 放置方塊與清除空氣皆改為 `applyPhysics = false`，避免相鄰的雙格高草、火把、告示牌等因方塊更新而脫落或變形，進而觸發無限重開與補放迴圈。
- **支援雙格高植物上下半部自動配對**：放置 `TALL_GRASS`、`LARGE_FERN`、`SUNFLOWER`、`LILAC`、`ROSE_BUSH`、`PEONY`、`TALL_SEAGRASS` 時，自動依下方是否為同種植物設定 `Bisected.Half.TOP` / `BOTTOM`。
- **草地與植物等效驗收容錯**：驗收與目標判斷時，若預期為 `TALL_GRASS`／`LARGE_FERN` 而現場為 `SHORT_GRASS`／`FERN`，或預期為 `GRASS_BLOCK`／`DIRT_PATH` 而現場為 `DIRT`，皆視為等效通過，不再反覆重開卡住。

### v1.1.5
- **修復建築隨從來回走動並永久鎖死樓層的問題**：當隨從認領方塊後超過 5 秒（100 tick）仍無法抵達時，會自動停止導航、清除舊路徑並釋放認領延後重試（讓其他位置的隨從能接手），超過重試上限則暫時略過並提示座標，避免整層被卡死的認領鎖住。
- **修正尋路失敗計數被來回踱步重置**：`VillagerMover` 現在只有在實際更靠近目標或成功墊出方塊時才會清除連續重規劃失敗計數；墊方塊脫困失敗時不再歸零計數，確保卡在坑洞或牆角時能正確升級脫困。

### v1.1.4
- **修復逐層驗收無限重開死鎖**：為每格方塊的驗收重開加入上限（最多 3 次），若因方塊物理更新或相鄰方塊影響導致反覆不符，超過上限後改為自動略過並提示，避免整層永久卡死。
- **排除暫時障礙方塊誤判**：逐層與最終驗收現在會自動略過其他隨從暫時挖開待還原的障礙方塊，避免誤判缺格而互相重開。
- **補齊驗收診斷資訊**：重新開啟或自動略過時，訊息會附上最多 3 筆具體座標與 `實際→預期` 材質名稱，方便快速定位問題。

### v1.1.3
- **建築改為嚴格逐層鎖定與每層即時驗收**：單人與多人協作模式皆鎖定在最低尚未完成的樓層施工，禁止在底層尚有缺格或暫緩重試時提前搶蓋上一層；每當準備進入下一層前，會自動檢查所有較低樓層的實際方塊（自動略過暫時墊腳鷹架），發現漏放或材質不符立即重新開啟並優先補齊，驗收通過則通知並推進至下一層。
- **卡住提示標明樓層**：當該層所有剩餘方塊暫緩重試或被他人認領時，系統提示會明確顯示目前鎖定等待中的樓層 `Y` 座標。

### v1.1.2
- **支援暫時破牆進出封閉室內並自動復原**：施工目標位於完全封閉的牆體內時，尋路器會於一般路線無法抵達後自動規劃暫時破牆開路（優先避開現成門洞與不可破壞方塊、受保護領地），於施工完成、完工或停止任務後依序將破開的外牆方塊完整放回原位；若隨從仍站在該格則暫緩還原以避免卡牆窒息。

### v1.1.1
- **修復建築尾聲全體隨從靜默停住無提示**：當剩餘方塊處於延後重試或被認領中導致暫時無法派工時，隨從會自動清理失效的幽靈認領、停止導航，並以節流方式主動提示剩餘格數與原因；方塊因視線受阻暫緩或略過時亦會顯示對應座標。
- **恢復施工立即清除暫緩冷卻**：於暫停後繼續建築時自動清除先前的延後重試冷卻與幽靈認領，讓所有協作隨從能立即重新接手。

### v1.1.0
- **收回隨從自動清空並歸還物資**：使用 `/abot dismiss`（含 `all`）或控制面板收回隨從時，獨立背包與最後一隻共用背包隨從的物資會自動清空並歸還給擁有者；若玩家背包已滿則掉落於腳邊（`player` 模式不更動玩家本體背包）。
- **獨立背包新增共用物資空間**：在 `independent` 模式下，每隻隨從保留各自獨立背包（吸物、工具），並額外享有一個玩家可放入物資的「共用物資空間」；隨從取用方塊或工具時順序為：自己背包 → 共用物資空間 → 其他隨從背包，並於建築缺料計算時一併加總。
- **墊腳方塊建材保護**：墊腳與搭橋移動不再隨意消耗進行中建築所需的建材，除非背包內的數量大於剩餘需求量（有多餘的數量）才允許作為墊腳方塊使用。
- **背包 GUI 上下頁切換列**：隨從背包介面底部新增導覽列，左下角「◀ 上一個背包」與右下角「下一個背包 ▶」可循環切換共用物資空間與所有隨從的獨立背包（同步防止點擊或 Shift-Click 誤動導覽列）。

### v1.0.2
- **修復牆上方塊缺料誤報**：自動將僅能作為方塊存在的材質（如牆上火把、牆上告示牌、吊掛告示牌、牆上旗幟、紅石線與絆線等）對應回背包實際物品材質，解決給予 `oak_sign`、`torch` 後仍持續誤報缺料或重複列出的問題。

### v1.0.1
- **跨隨從背包互通與格位互斥鎖**：在獨立背包模式下，同擁有者的隨從彼此可偵測、消耗物資與借用工具／武器（優先使用自己背包），建築缺料計算亦自動加總全隊背包；並透過格位互斥鎖確保同一物品／工具同一時間僅能由一隻隨從持有使用。

### v1.0.0（首個正式版）
- **正式版釋出**：彙整 Phase 1～4 全部核心功能，支援 Paper `26.3` / `26.4` / `26.4.1`（Java 25）獨立打包與 Modrinth 同步發布。
- **選區指令免召喚設定**：開放 `/avillager pos1` / `pos2` 免召喚隨從即可設定，並與 GUI 選區面板及後續召喚的新隨從即時同步。
- **多隨從協作建築與挖掘修復**：修復缺料補齊後恢復施工僅單一隨從動作的問題，改為同步暫停與喚醒同一建築專案下的所有協作隨從；並強化高空作業墊腳防摔、分散施工與最終補洞驗證。
- **資安防護全面強化**：限制選區體積上限防止 OOM、封鎖 `fill air` 破壞不可破壞方塊與生存模式容器、領地保護反射異常改為 Fail-Closed、補齊所有子 GUI 權限二次驗證、修補 Discord SSRF / GZIP 與 NBT 解壓炸彈 / GitHub 更新雜湊驗證與語言檔路徑穿越防護。
- **核心與操作穩定性修復**：修復背包開啟時切換模式或陣亡造成的複製與崩潰問題、修復幽靈建築專案複製、修復死亡重生離線遺失、修復挖掘不可破壞遮擋物卡死、修復選區／暫停狀態不同步與區塊卸載後永久凍結。

### v0.1.0（多隨從協作分散施工與高空作業防摔保護）
- **多隨從自動分散施工**：多隻隨從同時建造同一棟建築時，優先挑選與其他隨從保持至少 4.5 格水平距離的方塊（空間不足時自動改選最遠一格），不再擠在同一處施工。
- **高空作業主動墊腳與防摔**：施工模式下允許自由放置暫時墊腳方塊（上限 128 格）；目標在上方附近時主動墊高、前方有 2 格以上落差時提前搭橋、懸空下墜時立即腳下補方塊並清除摔落距離。
- **完工／停止完整回收**：施工期間不提早拆掉腳下與周圍墊腳方塊，待建築完成、暫停或停止任務時統一依 LIFO 順序挖除還原。

### v0.1.0（建築進度跨死亡保留、預設起點、死亡重生走回與多隨從協作建築）
- **建築進度改為玩家名下持久化**：隨從在施工中死亡或被收回後，未完成的建築不會再消失，重新召喚後即可在「建築管理面板」或 `/avillager resume` 直接繼續施工。
- **預先設定建築起點**：新增 `/avillager build origin [h...|<x> <y> <z>]` 與面板「設定建築起點（錨點）」按鈕，無隨從時也能先開啟 `/avillager build` 設定起點與讀取藍圖，之後再召喚隨從出來蓋；未開工藍圖可自動平移至新起點。
- **死亡自動於玩家附近重生並走回續作**：`config.yml` 新增 `death.auto-respawn-near-player`（預設 `true`）、`death.respawn-delay-ticks`（預設 `40`）與 `death.walk-back-to-death-location`（預設 `true`），隨從死亡後預設重新召喚「原本那一隻」並自動步行返回死亡地點繼續原本的任務。
- **多隨從協作建築**：`BuildJob` 支援方塊認領表避免多隻隨從搶放同一格，面板新增「呼叫協作隨從一同建築」按鈕與 `/avillager build coop` 指令；`config.yml` 的 `max-bots-per-player: 1` 明確限制普通玩家預設同時只能召喚 1 隻（管理員權限 `avillager.admin` 不受限制）。
- 新增 `BuildJobTest` 單元測試驗證協作認領、亂序完成游標推進與未開工藍圖平移。

### v0.1.0（修復建築墊方塊爬升卡住問題）
- 修復 `VillagerMover` 建築時無法墊方塊上去的問題：新增目標距離進度追蹤（避免在高牆下繞圈重置卡住計數）、加入村民淨空高度檢查與四向相鄰欄位回退、墊方塊時改為穩定站上頂部並暫停原版尋路避免被拉下柱子，以及避免提前拆掉腳下支撐柱。
- 新增 `VillagerMoverTest` 單元測試驗證觸發門檻與候選步進方向。

### v0.1.0（修復建築缺洞、多專案保留、選區子頁面與協作大量派出）
- 修復建築視線受阻時直接跳格導致屋頂／牆面殘留空洞與泥土的問題，改為延後重試並於完工前執行最終完整性驗證補洞。
- 修復多隨從協作完工時重複廣播完成訊息的問題。
- 建築任務升級為多專案持久化保存（含各自固定起始點，避免移位），完成後仍會保留直到使用者手動移除。
- 將「設定選區」與「挖掘選區」移至藍圖管理面板的子頁面，並支援多隨從協作挖掘。
- 新增 GUI 協作大量派出面板（支援 `+1` / `+3` / `+5` / `+10` / 全部現有隨從加入 / 停止協作），適用建築專案與挖掘選區。

### v0.1.0（設定檔與多語言檔自動合併更新）
- 新增 `YamlAutoUpdater`：自動比對並補齊 `config.yml` 與語言檔缺少的新鍵值（保留原有設定值、自訂翻譯與註解；無缺漏則不改寫檔案）。
- 新增 `LanguageManager` 與預設語言檔 `lang/zh_TW.yml`（繁體中文，預設）、`lang/en_US.yml`（英文），`config.yml` 新增 `language` 欄位並整合至啟動流程、`/avillager reload` 與更新提示。
- 新增 `YamlAutoUpdaterTest` 與 `LanguageManagerTest`（含 `zh_TW` 與 `en_US` 鍵值一致性驗證）。

### v0.1.0（GitHub 自動更新、穩定性修正與 UX 強化）
- 新增 GitHub 自動更新模組（`UpdateChannel`、`GitHubReleaseParser`、`UpdateStateStore`、`GitHubUpdater`、`UpdateNotifyListener`）：支援依 MC 版本篩選最新 `release` / `prerelease` / `all` 資產、啟動自動檢查、管理員登入通知，並以驗證後刪除舊 `.jar` 取代新檔的方式更新（相容 Windows 鎖檔重啟清除）。
- 修復核心與行動邏輯 Bug：`tickAll` 快照防止 `ConcurrentModificationException`、建築進度 `BuildJob` 持久化不遺失、`PLAYER` 背包模式擁有者離線不誤吸掉落物、`MineAction` 工具格位競態與未載入區塊同步暫停、`BotProtectionListener` 死亡先回收墊方塊與排除同主人隨從互打、`VillagerMover` 保存並還原原方塊 `BlockData` 與延後回收離線墊方塊、高頻寫檔改用 dirty flag 批次存檔。
- 強化指令與 GUI 使用體驗：修復 9 個子指令忽略 `@編號` 的問題、`BuildManagerGui` 正確傳入 `botManager` 並支援 `.litematic`、高風險按鈕（收回隨從／清除建築）加入 Shift + 左鍵確認、顯示目前 `pos1`/`pos2` 座標與動態背包格數、GUI 空白格填補玻璃片、強化 Tab 補全前綴過濾與動態方塊材質清單。

### v0.1.0（建築管理、墊方塊移動、撿物、Discord 藍圖、CoreProtect 與領地保護）
- 新增 `InventoryHelper`：跨組自動切換建材、即時同步開啟中背包 GUI，並以 `Component.translatable` 依玩家遊戲語言顯示缺少的物品名稱。
- 新增 `VillagerMover`：除跟隨玩家外禁止直接傳送村民，改為墊方塊爬升/搭橋並於離開或停止時自動挖回歸還背包。
- 新增 `BuildJob` 與 `BuildManagerGui`（`/avillager build`）：建築進度獨立保留，切換去跟隨或撿物不會遺失進度。
- 新增 `PickupAction`（`/avillager pickup`）與身邊掉落物自動吸入背包機制。
- 新增 `DiscordBlueprintService` 與 `BlueprintTextParser`（`/avillager dc upload|fetch`）：支援 Webhook 上傳與 Discord 頻道/附件/網址藍圖讀取。
- 新增 `CoreProtectBridge`（`#avillager:<玩家名>`，支援 `/co i`）與 `RegionProtectionBridge`（`WorldGuard`、`Residence` 與可選 Bukkit 事件權限檢查）。

### v0.1.0（Phase 3 & Phase 4）
- 修復村民於夜晚自行跑去睡覺的問題：清除原版 Brain 記憶（`HOME`、`JOB_SITE`、`POTENTIAL_JOB_SITE`、`MEETING_POINT`）、刷新 `LAST_SLEPT`，並於排程即時喚醒誤睡的隨從。
- 強化 `/avillager pos1` / `pos2` 指令：支援無參數（腳下）、附帶 `h...`（如 `h`、`hit`、`here` 選取玩家看著的方塊，最遠 120 格）、以及直接輸入座標 `<x> <y> <z>`（支援 `~` 相對座標）與對應 Tab 補全。
- 新增 `FillAction` 逐格填充／建築放置任務（支援缺料自動暫停提醒、`/avillager resume` 繼續、創造模式免耗材）。
- 新增 `HouseBlueprint` 參數化房屋生成器（支援斜頂 `gable` 與平頂 `flat`、地板、牆柱、正門與窗戶）。
- 新增 `PromptExporter`（Adventure `ClickEvent.copyToClipboard` 一鍵複製提示詞，含座標、選區與背包摘要）。
- 新增 `CommandParser`（支援 `/avillager run` 短指令解析與未來書與筆 `parseBatch` 批次介面）。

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
