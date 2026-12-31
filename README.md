<h1 align="center">
  <img src="docs/images/cover.svg" width="100%" alt="弹幕 API Android · 手机开服务，大屏看弹幕">
</h1>

用安卓手机或平板，给支持 **自定义弹幕 API** 的播放器提供弹幕。

<p align="center">
  <a href="https://github.com/lilixu3/danmu-api-android/releases/latest"><img src="docs/images/download-link.svg" width="92" height="40" alt="下载最新版 APK"></a>
  <a href="#后台设置"><img src="docs/images/background-link.svg" width="92" height="40" alt="后台设置"></a>
  <a href="#常见问题"><img src="docs/images/faq-link.svg" width="92" height="40" alt="常见问题"></a>
</p>

## 快速上手

### 1　安装并启动

多数手机在[下载页](https://github.com/lilixu3/danmu-api-android/releases/latest)选 `arm64-v8a` 版即可。

<details>
<summary>其他机型怎么选？无法安装怎么办？</summary>

- 需要 Android 7.0 或更高版本。旧款 32 位 ARM 设备选 `armeabi-v7a`，64 位 x86 设备或模拟器选 `x86_64`。
- 如果系统提示不允许安装，确认 APK 来自本项目的下载页，再按提示允许当前浏览器或文件管理器安装应用。安装完成后可以关掉这项权限。

</details>

首次打开选 **普通模式**，按引导下载 **稳定版** 核心，允许通知。连接电视等其他设备时，按提示允许 **局域网访问**。

点 **启动服务**，等首页显示 **服务运行中**。

### 2　按播放设备选地址

让手机和播放设备连同一个 Wi-Fi。电视或电脑也可以用网线接到同一路由器。

在首页 **访问入口** 选地址，点右侧的复制图标。

<img src="docs/images/address.svg" width="540" alt="电视、电脑或另一台手机选 IPv4，运行弹幕 API 的这台手机选本机。">

### 3　在播放器里打开弹幕

在 **自定义弹幕 API** 里粘贴完整地址并保存。播放视频时打开弹幕，搜索片名，选中对应剧集。

> 保留地址里的路径和令牌（Token）。发截图或日志前，请遮住令牌。

## 后台设置

### 使用 Shizuku 独立运行服务

已安装 Shizuku 的用户可以先启动 Shizuku，再到弹幕API 首页或 **设置 → 运行模式** 选择 **Shizuku**。首次切换时按提示授权，回到首页启动服务。未获得授权时会保留当前模式。

服务启动后，从最近任务里划掉弹幕API，播放器仍可连接。要停止服务，请在首页点 **停止服务**。重启手机后，请先确认 Shizuku 已运行，再启动弹幕服务。

Shizuku 模式会以较高权限运行核心，请只使用可信来源的核心。这个模式使用独立的数据目录，切换后请核对配置和播放地址。

### 普通模式

**锁屏就断连？** 普通模式先查这三项。

<p><img src="docs/images/background.svg" width="540" alt="电池使用设为无限制，允许后台联网，在最近任务里锁定应用卡片。"></p>

**点开你的手机品牌** 查看步骤。不同版本的菜单名称可能有差别，可以在系统设置里搜加粗的词。

<details>
<summary><strong>通用设置</strong>　适用于各品牌 Android 设备</summary>

1. 长按「弹幕API」图标 → **应用信息**，允许通知。打开 **电池**，选「不受限制」或「允许后台活动」。看视频时先关掉超级省电模式。
2. 在 **联网管理** 或 **省流量模式** 里允许后台使用 Wi-Fi。需要移动网络时，也允许后台使用移动数据。
3. 打开最近任务，保留应用卡片，有小锁就锁定，避免一键清理时关掉服务。
4. 如果有 **休眠应用**、**后台冻结** 或 **智能省电** 名单，解除对「弹幕API」的限制。需要开机自启时，在 **自启动管理** 里允许它自启动。

</details>

<details>
<summary><strong>小米 · Redmi · POCO</strong>　澎湃 OS / MIUI</summary>

1. 长按应用图标 → 应用信息 → **省电策略**（或「电池省电策略」）→ **无限制**。
2. 在设置里搜 **后台自启动** 或 **自启动**，允许「弹幕API」自启动。这个开关和省电策略要分别设置。
3. 打开最近任务，长按或下拉应用卡片，点小锁。开启了省流量时，再到 **联网管理** 放行后台联网。

[小米自启动权限说明](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=1624)

</details>

<details>
<summary><strong>OPPO · 一加 · realme</strong>　ColorOS 等</summary>

1. 长按应用图标 → 应用信息 → **电池使用** 或 **耗电管理**，开启「允许后台活动」或「完全后台行为」。
2. 搜 **自启动** 或 **自动启动**，允许「弹幕API」。旧版可从应用管理或手机管家进入。
3. 如果有 **应用速冻**、后台冻结或深度睡眠，把「弹幕API」移出限制名单。
4. 在最近任务的卡片菜单中选「锁定」或「保留」。

realme UI 和部分 OxygenOS 机型也可按这些关键词查找。[OPPO 支持中心](https://support.oppo.com/)

</details>

<details>
<summary><strong>vivo · iQOO</strong>　OriginOS / Funtouch OS</summary>

1. 设置 → 电池 → **后台耗电管理** 或 **后台高耗电** → 弹幕API → **允许后台高耗电**（也叫「允许后台耗电」）。
2. i 管家 → 流量管理 → **省流量模式**，解除对「弹幕API」的后台联网限制。部分机型在 **联网管理** 里设置。
3. 设置 → 应用与权限 → 权限管理 → **自启动**，允许「弹幕API」。也可从 i 管家 → 应用管理 → 权限管理进入。
4. 如有 **电池优化**，选「不优化」或「不受限制」。下拉最近任务里的应用卡片，看到小锁即可。

请手动核对第 1 项。即使电池优化已关闭，App 也无法可靠判断这项权限。开启后可能更耗电。

[vivo 后台联网说明](https://kefu.vivo.com.cn/robot/imgmsgData/2b2494c1a8224d1f80cc412b485e7cf6/index_1.html) · [用户实测与解决过程](https://github.com/lilixu3/danmu-api-android/issues/60)

</details>

<details>
<summary><strong>华为手机和平板</strong>　EMUI / 鸿蒙</summary>

以下步骤适用于 EMUI 或鸿蒙 4.x 及以下系统。

1. 搜 **应用启动管理** → 弹幕API → 关闭「自动管理」，勾选 **允许后台活动**。
2. 搜 **电池优化** → 所有应用 → 弹幕API → **不允许**。这里指不允许系统对它做电池优化。
3. 在最近任务里下拉应用卡片加锁。如果有 **休眠时始终保持网络连接**，也可以开启。

**通过「卓易通」运行时**，后台运行还受宿主应用和系统限制，上面的菜单可能不适用。服务被暂停后，请重新打开弹幕API，回到首页启动服务。

[华为后台运行说明](https://consumer.huawei.com/cn/support/content/zh-cn00428704/)

</details>

<details>
<summary><strong>荣耀</strong>　MagicOS</summary>

1. 搜 **应用启动管理** → 弹幕API → 关闭「自动管理」，勾选 **允许后台活动**。需要开机启动时，同时允许自启动。
2. 搜 **电池优化** → 所有应用 → 弹幕API → **不允许**，让系统跳过对它的电池优化。
3. 下拉最近任务里的应用卡片加锁。关闭省电模式，如有 **休眠时始终保持网络连接**，建议开启。

[荣耀后台运行说明](https://www.honor.com/cn/support/content/zh-cn00428704/)

</details>

<details>
<summary><strong>三星 Galaxy</strong>　One UI</summary>

1. 设置 → 电池 → **后台使用限制**，从「休眠应用」和「深度休眠应用」移除「弹幕API」。
2. 把它加入 **从不休眠的应用**。如果应用信息 → 电池里有「不受限制」，也选上它。

[三星后台应用设置说明](https://www.samsung.com/us/support/galaxy-battery/optimization/)

</details>

**怎么验证？** 启动服务，切到播放器，等 30 秒再用同一弹幕源搜同一部片。如果仍断连，每次只改一项再试。

## 常见问题

<details>
<summary><strong>同一个 Wi-Fi 下，电视连不上？</strong></summary>

1. 确认首页显示「服务运行中」，手机已允许局域网访问。电视要用 **IPv4**，只有在这台手机上播放才选「本机」。
2. 从首页重新复制完整地址。换过网络或重启路由器后，手机的地址可能变了。
3. 在电视上搜索一次弹幕，打开手机的 **工具 → 请求记录**。如果没有新记录，检查是否用了访客网络，或路由器是否启用了 AP 隔离、客户端隔离。把两台设备接入能互相访问的家庭网络。

</details>

<details>
<summary><strong>能连上，但画面里没有弹幕？</strong></summary>

播放时打开弹幕开关，重新搜索片名，再看 **工具 → 请求记录**。

- **没有新记录**　检查播放器保存的完整地址和局域网权限。
- **有新记录**　核对片名、季和集数。打开 **工具 → 来源探测**，换一个能正常响应的弹幕源再试。仍有问题时，查看 **工具 → 运行日志**。

</details>

<details>
<summary><strong>通知一直在，正常吗？</strong></summary>

普通模式运行时，通知栏会一直显示服务通知，方便你确认服务状态。如果通知消失且播放器连不上，回首页检查服务是否仍在运行。

</details>

<details>
<summary><strong>调过后台设置，服务还是会停？</strong></summary>

先检查是否开启了超级省电，或其他手机管家是否把「弹幕API」加入了休眠名单。再按[后台设置](#后台设置)核对电池和联网限制。

内存不足、过热、极端省电或手动强行停止都可能中断服务。如果经常异常退出，可在 **设置 → 运行模式 → 无障碍保活** 中按需启用系统无障碍服务，辅助重新启动。电池和联网权限仍要单独设置。

</details>

<details>
<summary><strong>重启手机后，怎样让服务自动启动？</strong></summary>

普通模式下要检查两处开关。

1. 弹幕API → 设置 → 运行模式 → 打开 **开机自启**。
2. 手机系统设置 → 搜 **自启动**，如果有这个开关，允许「弹幕API」自启动。

首次安装或系统更新后，部分机型需要先手动打开一次 App，按提示重新授权。

</details>

<details>
<summary><strong>核心更新失败或提示缺少依赖？</strong></summary>

- **下载失败**　打开 **设置 → 下载与更新**，换一条 GitHub 线路，再到 **核心** 页重试。
- **缺少依赖**　在出现提示的页面点 **修复依赖**。如果选择在线修复，按提示先选一条可用的 GitHub 线路。
- **仍然失败**　到 **工具 → 运行诊断** 查看检查结果。反馈时可在 **设置 → 关于** 复制版本信息，并附上遮住令牌的相关日志。

</details>

## 更多功能

<details>
<summary><strong>下载、导入、换源和同步在哪？</strong></summary>

| 想做什么 | 在哪里找 |
| --- | --- |
| 搜索并批量保存弹幕 | 工具 → 弹幕下载 |
| 导入、预览和管理弹幕文件 | 工具 → 本地弹幕 |
| 把弹幕发给播放器 | 工具 → 弹幕推送 |
| 调整弹幕来源、过滤或合并规则 | 工具 → 配置管理 |
| 切换网络线路 | 设置 → 网络设置 |
| 更新、切换或回退核心 | 核心 |
| 扫码同步或使用 WebDAV 备份 | 设置 → 备份与恢复 |
| 检查接口返回结果 | 工具 → 接口调试 |
| 配置外网访问 | 工具 → 内网穿透 |

部分功能取决于核心版本、系统和设备。

</details>

---

<p align="center">
  <a href="https://github.com/lilixu3/danmu-api-android/discussions">使用讨论</a>
  &nbsp; · &nbsp; <a href="https://github.com/lilixu3/danmu-api-android/issues">反馈问题</a>
  &nbsp; · &nbsp; <a href="#快速上手">快速上手 ↑</a>
</p>
