/*
 * Foxy Clipboard Sync JS provider.
 * The host supplies lifecycle, clipboard, HTTP, WebSocket, crypto, and storage
 * primitives. Backends and sync policy live in this plugin.
 */
(() => {
  const backends = new Map();
  const PROFILE_COUNT = 20;
  const STRINGS = {
    en: {
      name: 'Foxy Clipboard Sync',
      clipboardSyncLabel: 'Clipboard Sync (JS)',
      defaultProfileName: 'Sync profile %1',
      profileEditor: 'Current profile',
      screenshots: 'Sync recent screenshots',
      profileName: 'Profile name',
      profileEnabled: 'Enable this profile',
      backend: 'Backend',
      backendKdeSingle: 'KDE Connect currently supports only one sync profile per plugin instance.',
      endpoint: 'Service URL',
      endpointOneClip: 'OneClip service URL',
      endpointClipCascade: 'ClipCascade service URL',
      deviceName: 'Device name',
      username: 'Username',
      password: 'Password',
      interval: 'Polling interval (seconds)',
      minText: 'Minimum text length',
      minTextDescription: 'Text shorter than this number of characters will not sync through this profile; 0 means unlimited.',
      maxText: 'Maximum text length',
      maxTextDescription: 'Text longer than this number of characters will not sync through this profile; 0 means unlimited.',
      maxMediaMb: 'Media size limit (MB)',
      maxMediaMbDescription: 'Images or files larger than this limit will not sync through this profile; 0 means unlimited.',
      blockedExtensions: 'Blocked extensions',
      salt: 'Encryption salt',
      rounds: 'Key derivation rounds',
      cipher: 'Enable encryption',
      noProfiles: 'Configure at least one sync profile in the plugin settings first',
      multipleKdeProfiles: 'KDE Connect currently supports only one enabled sync profile. Disable the other KDE Connect profiles.',
      httpError: 'HTTP %1',
      loginRejected: 'Login rejected',
      clipcascadeHandshakeTimeout: 'ClipCascade STOMP handshake timed out',
      signalRHandshakeFailed: 'SyncClipboard SignalR negotiation failed',
      clipcascadeClosed: 'ClipCascade websocket closed',
      clipcascadeDisconnected: 'ClipCascade socket disconnected',
      peerCertificateChanged: 'Peer certificate changed',
      peerIdentityMismatch: 'KDE Connect peer identity mismatch',
      connectionUnavailable: 'Device connection is unavailable',
      pairRequestSent: 'Pairing request sent over the connection; waiting for the other device to accept',
      invalidKdeIdentity: 'Invalid KDE Connect identity',
      kdeIdentityWrongTarget: 'KDE Connect identity targets another device',
      invalidKdePeer: 'Invalid KDE Connect peer',
      kdePeerNotSelected: 'KDE Connect peer is not selected',
      pairRejected: 'The other device rejected or cancelled pairing',
      paired: 'Paired',
      connectionDisconnected: 'Connection disconnected',
      deviceNotDiscovered: 'Device is not in the discovery list; discover again',
      pairRequestFailed: 'Pairing request failed: %1',
      testAppLabel: 'Test sync connection',
      testDialogTitle: 'Clipboard Sync',
      noProfilesMessage: 'Configure a sync profile first.',
      close: 'Close',
      done: 'Done',
      connectionSuccess: '%1: Connected',
      connectionStatusTitle: 'Sync connection status',
      kdeAppLabel: 'KDE Connect devices & pairing',
      kdeProfileMissing: 'Enable a KDE Connect profile in the plugin settings first.',
      kdePairUnavailableTitle: 'KDE Connect pairing unavailable',
      kdePairProviderRequired: 'Enable this JavaScript sync provider in Clipboard Sync settings before pairing, so the background sync service keeps the pairing connection.',
      kdePairFailedTitle: 'KDE Connect pairing failed',
      kdePairServiceStopped: 'The clipboard sync background service is not running. Reselect the JavaScript sync provider and try again.',
      kdePairSending: 'Sending a pairing request through the background sync service. Accept it on your computer.',
      kdeDevicesTitle: 'KDE Connect devices',
      kdeNoDevicesPrompt: 'No devices found yet. Make sure both devices are on the same LAN, then tap Discover again.',
      kdeDiscoverAgain: 'Discover again',
      kdePairDevice: 'Pair %1',
      kdePairingTitle: 'KDE Connect pairing',
      kdePairAccepted: 'Accepted the pairing request from %1. Verification code: %2',
      kdeDiscoverDevices: 'Discover devices',
      kdeNoDevices: 'No devices found yet. Enable the KDE Connect profile and make sure both devices are on the same LAN, then try again later.',
      kdeAcceptDevice: 'Accept %1 · %2',
    },
    'zh-CN': {
      name: 'Foxy 剪贴板同步',
      clipboardSyncLabel: '剪贴板同步（JS）',
      defaultProfileName: '同步档案 %1',
      profileEditor: '当前档案',
      screenshots: '同步最近截图',
      profileName: '档案名称',
      profileEnabled: '启用此档案',
      backend: '后端',
      backendKdeSingle: 'KDE Connect 当前每个插件实例只支持一个同步档案。',
      endpoint: '服务地址',
      endpointOneClip: 'OneClip 服务地址',
      endpointClipCascade: 'ClipCascade 服务地址',
      deviceName: '设备名称',
      username: '用户名',
      password: '密码',
      interval: '轮询间隔（秒）',
      minText: '最短文本长度',
      minTextDescription: '短于此字符数的文本不会通过本档案同步；0 表示不限制。',
      maxText: '最长文本长度',
      maxTextDescription: '长于此字符数的文本不会通过本档案同步；0 表示不限制。',
      maxMediaMb: '媒体大小上限（MB）',
      maxMediaMbDescription: '超过此大小的图片或文件不会通过本档案同步；0 表示不限制。',
      blockedExtensions: '屏蔽扩展名',
      salt: '加密盐值',
      rounds: '密钥派生轮数',
      cipher: '启用加密',
      noProfiles: '请先在插件设置中配置至少一个同步档案',
      multipleKdeProfiles: 'KDE Connect 当前只支持一个启用的同步档案，请停用其他 KDE Connect 档案',
      httpError: 'HTTP %1',
      loginRejected: '登录被拒绝',
      clipcascadeHandshakeTimeout: 'ClipCascade STOMP 握手超时',
      signalRHandshakeFailed: 'SyncClipboard SignalR 协商失败',
      clipcascadeClosed: 'ClipCascade WebSocket 已关闭',
      clipcascadeDisconnected: 'ClipCascade 连接已断开',
      peerCertificateChanged: '对方证书已变更',
      peerIdentityMismatch: 'KDE Connect 对方身份不匹配',
      connectionUnavailable: '设备连接不可用',
      pairRequestSent: '配对请求已写入连接，等待对方接受',
      invalidKdeIdentity: '无效的 KDE Connect 身份',
      kdeIdentityWrongTarget: 'KDE Connect 身份指向了其他设备',
      invalidKdePeer: '无效的 KDE Connect 设备',
      kdePeerNotSelected: '未选择 KDE Connect 设备',
      pairRejected: '对方已拒绝或取消配对',
      paired: '已配对',
      connectionDisconnected: '连接已断开',
      deviceNotDiscovered: '设备不在发现列表中，请重新发现',
      pairRequestFailed: '配对请求失败：%1',
      testAppLabel: '测试同步连接',
      testDialogTitle: '剪贴板同步',
      noProfilesMessage: '请先配置同步档案。',
      close: '关闭',
      done: '完成',
      connectionSuccess: '%1: 连接成功',
      connectionStatusTitle: '同步连接状态',
      kdeAppLabel: 'KDE Connect 设备与配对',
      kdeProfileMissing: '请先在插件设置中启用 KDE Connect 档案。',
      kdePairUnavailableTitle: 'KDE Connect 配对不可用',
      kdePairProviderRequired: '请先在剪贴板同步设置中启用此 JavaScript 同步提供方，再发起配对。这样配对连接会由后台同步服务保持。',
      kdePairFailedTitle: 'KDE Connect 配对失败',
      kdePairServiceStopped: '剪贴板同步后台服务未运行。请重新选择 JavaScript 同步提供方后再试。',
      kdePairSending: '正在通过后台同步服务发送配对请求。请在电脑上接受配对。',
      kdeDevicesTitle: 'KDE Connect 设备',
      kdeNoDevicesPrompt: '尚未发现设备。请确认双方在同一局域网，然后再次点击发现设备。',
      kdeDiscoverAgain: '再次发现',
      kdePairDevice: '匹配 %1',
      kdePairingTitle: 'KDE Connect 配对',
      kdePairAccepted: '已接受 %1 的配对请求。校验码：%2',
      kdeDiscoverDevices: '发现设备',
      kdeNoDevices: '尚未发现设备。启用 KDE Connect 档案并确保两台设备处于同一局域网，然后稍后重试。',
      kdeAcceptDevice: '接受 %1 · %2',
    },
    'zh-TW': {
      name: 'Foxy 剪貼簿同步',
      clipboardSyncLabel: '剪貼簿同步（JS）',
      defaultProfileName: '同步設定檔 %1',
      profileEditor: '目前設定檔',
      screenshots: '同步最近截圖',
      profileName: '設定檔名稱',
      profileEnabled: '啟用此設定檔',
      backend: '後端',
      backendKdeSingle: 'KDE Connect 目前每個外掛執行個體只支援一個同步設定檔。',
      endpoint: '服務位址',
      endpointOneClip: 'OneClip 服務位址',
      endpointClipCascade: 'ClipCascade 服務位址',
      deviceName: '裝置名稱',
      username: '使用者名稱',
      password: '密碼',
      interval: '輪詢間隔（秒）',
      minText: '最短文字長度',
      minTextDescription: '短於此字元數的文字不會透過此設定檔同步；0 表示不限制。',
      maxText: '最長文字長度',
      maxTextDescription: '長於此字元數的文字不會透過此設定檔同步；0 表示不限制。',
      maxMediaMb: '媒體大小上限（MB）',
      maxMediaMbDescription: '超過此大小的圖片或檔案不會透過此設定檔同步；0 表示不限制。',
      blockedExtensions: '封鎖副檔名',
      salt: '加密鹽值',
      rounds: '金鑰衍生輪數',
      cipher: '啟用加密',
      noProfiles: '請先在外掛設定中設定至少一個同步設定檔',
      multipleKdeProfiles: 'KDE Connect 目前只支援一個啟用的同步設定檔，請停用其他 KDE Connect 設定檔',
      httpError: 'HTTP %1',
      loginRejected: '登入被拒絕',
      clipcascadeHandshakeTimeout: 'ClipCascade STOMP 握手逾時',
      signalRHandshakeFailed: 'SyncClipboard SignalR 協商失敗',
      clipcascadeClosed: 'ClipCascade WebSocket 已關閉',
      clipcascadeDisconnected: 'ClipCascade 連線已中斷',
      peerCertificateChanged: '對方憑證已變更',
      peerIdentityMismatch: 'KDE Connect 對方身分不符',
      connectionUnavailable: '裝置連線無法使用',
      pairRequestSent: '配對要求已寫入連線，等待對方接受',
      invalidKdeIdentity: '無效的 KDE Connect 身分',
      kdeIdentityWrongTarget: 'KDE Connect 身分指向其他裝置',
      invalidKdePeer: '無效的 KDE Connect 裝置',
      kdePeerNotSelected: '未選擇 KDE Connect 裝置',
      pairRejected: '對方已拒絕或取消配對',
      paired: '已配對',
      connectionDisconnected: '連線已中斷',
      deviceNotDiscovered: '裝置不在探索清單中，請重新探索',
      pairRequestFailed: '配對要求失敗：%1',
      testAppLabel: '測試同步連線',
      testDialogTitle: '剪貼簿同步',
      noProfilesMessage: '請先設定同步設定檔。',
      close: '關閉',
      done: '完成',
      connectionSuccess: '%1: 連線成功',
      connectionStatusTitle: '同步連線狀態',
      kdeAppLabel: 'KDE Connect 裝置與配對',
      kdeProfileMissing: '請先在外掛設定中啟用 KDE Connect 設定檔。',
      kdePairUnavailableTitle: 'KDE Connect 配對無法使用',
      kdePairProviderRequired: '請先於剪貼簿同步設定中啟用此 JavaScript 同步提供者，再發起配對。這樣配對連線會由背景同步服務保持。',
      kdePairFailedTitle: 'KDE Connect 配對失敗',
      kdePairServiceStopped: '剪貼簿同步背景服務未執行。請重新選擇 JavaScript 同步提供者後再試。',
      kdePairSending: '正在透過背景同步服務傳送配對要求。請在電腦上接受配對。',
      kdeDevicesTitle: 'KDE Connect 裝置',
      kdeNoDevicesPrompt: '尚未探索到裝置。請確認雙方位於同一區網，然後再次點擊探索裝置。',
      kdeDiscoverAgain: '再次探索',
      kdePairDevice: '配對 %1',
      kdePairingTitle: 'KDE Connect 配對',
      kdePairAccepted: '已接受 %1 的配對要求。驗證碼：%2',
      kdeDiscoverDevices: '探索裝置',
      kdeNoDevices: '尚未探索到裝置。啟用 KDE Connect 設定檔並確認兩台裝置位於同一區網，然後稍後重試。',
      kdeAcceptDevice: '接受 %1 · %2',
    },
  };

  function stringsFor(locale) {
    const tag = String(locale || 'en').toLowerCase().replace(/_/g, '-');
    if (tag.includes('hant') || tag.startsWith('zh-tw') || tag.startsWith('zh-hk') || tag.startsWith('zh-mo')) {
      return STRINGS['zh-TW'];
    }
    if (tag.startsWith('zh')) return STRINGS['zh-CN'];
    return STRINGS.en;
  }

  function format(template, ...values) {
    return String(template).replace(/%(\d+)/g, (match, index) => {
      const value = values[Number(index) - 1];
      return value === undefined ? match : String(value);
    });
  }

  function localizedLabel(key) {
    return {
      en: STRINGS.en[key],
      'zh-CN': STRINGS['zh-CN'][key],
      'zh-TW': STRINGS['zh-TW'][key],
    };
  }
  const KDE_PORT_MIN = 1716;
  const KDE_PORT_MAX = 1764;
  let profiles = [];
  let intervalHandle = null;
  const lastRemote = new Map();
  const lastRemoteText = new Map();
  const lastRemoteMedia = new Map();
  const deletedRemoteText = new Map();
  const deletedRemoteHash = new Map();
  const profileQueues = new Map();
  const lastLocalText = new Map();
  const lastLocalEntry = new Map();
  const lastRemoteMediaHash = new Map();
  const LOCAL_ECHO_WINDOW_MS = 30 * 1000;
  const sockets = new Map();
  const kdeConnecting = new Set();
  const signalRSockets = new Map();
  const signalRConnecting = new Map();
  const signalRPendingEchoes = new Map();
  const clipConnecting = new Map();
  const clipReady = new Map();
  const derivedKeys = new Map();
  let screenshotsEnabled = false;
  let mediaWatchActive = false;
  let handledScreenshots = [];

  function trimEndpoint(value) {
    return String(value || '').trim().replace(/\/+$/, '');
  }

  function enqueue(profile, operation) {
    const previous = profileQueues.get(profile.id) || Promise.resolve();
    const current = previous
      .catch(() => undefined)
      .then(operation);
    profileQueues.set(profile.id, current);
    const clear = () => {
      if (profileQueues.get(profile.id) === current) profileQueues.delete(profile.id);
    };
    current.then(clear, clear);
    return current;
  }

  function profileFrom(settings, slot, configuredSecrets = []) {
    const prefix = `profile${slot}_`;
    if (settings[`${prefix}enabled`] !== 'true') return null;
    const backend = settings[`${prefix}backend`];
    const endpointKey = backend === 'oneclip' ? `${prefix}endpointOneClip`
      : backend === 'clipcascade' ? `${prefix}endpointClipCascade` : `${prefix}endpoint`;
    const endpoint = trimEndpoint(settings[endpointKey]);
    if (!backends.has(backend) || (backend !== 'kdeconnect' && !endpoint)) return null;
    return {
      id: `profile${slot}`,
      name: String(settings[`${prefix}name`] || format(stringsFor(foxy.locale).defaultProfileName, slot)).trim(),
      backend,
      endpoint,
      deviceId: settings[`${prefix}deviceId`] || '',
      deviceName: settings[`${prefix}deviceName`] || 'Foxy',
      username: settings[`${prefix}username`] || '',
      credential: configuredSecrets.includes(`${prefix}password`) ? `${prefix}password` : '',
      interval: Math.max(1, Math.min(60, Number(settings[`${prefix}interval`] || 10))),
      minText: Math.max(0, Number(settings[`${prefix}minText`] || 0)),
      maxText: Math.max(0, Number(settings[`${prefix}maxText`] || 0)),
      maxMediaBytes: Math.max(0, Number(settings[`${prefix}maxMediaMb`] || 0)) * 1024 * 1024,
      blockedExtensions: String(settings[`${prefix}blockedExtensions`] || '')
        .split(/[\s,;]+/)
        .map(value => value.trim().toLowerCase().replace(/^\./, ''))
        .filter(Boolean),
      salt: settings[`${prefix}salt`] || '',
      rounds: Math.max(1, Number(settings[`${prefix}rounds`] || 664937)),
      cipher: settings[`${prefix}cipher`] !== 'false',
      screenshots: settings.screenshots === 'true',
    };
  }

  function endpointBase(profile) {
    return profile.endpoint.replace(/\/SyncClipboard\.json$/i, '').replace(/\/+$/, '');
  }

  const kdePeers = new Map();
  const kdeSockets = new Map();
  let kdeListenerId = '';
  let kdeTcpPort = 0;
  let kdeUdpId = '';
  let kdeDiscoverHandle = null;
  let kdeDeviceId = '';
  let kdeLocalPublicKey = '';

  function kdeCompareBase64(left, right) {
    const leftLength = foxy.binary.byteLength(left);
    const rightLength = foxy.binary.byteLength(right);
    const shared = Math.min(leftLength, rightLength);
    for (let index = 0; index < shared; index++) {
      const a = foxy.binary.readUInt8(left, index);
      const b = foxy.binary.readUInt8(right, index);
      if (a !== b) return a < b ? -1 : 1;
    }
    return leftLength === rightLength ? 0 : leftLength < rightLength ? -1 : 1;
  }

  function kdeVerificationKey(remotePublicKey, timestamp) {
    if (!kdeLocalPublicKey || !remotePublicKey) return '';
    const localBeforeRemote = kdeCompareBase64(kdeLocalPublicKey, remotePublicKey) < 0;
    let combined = foxy.binary.concatBase64(
      localBeforeRemote ? remotePublicKey : kdeLocalPublicKey,
      localBeforeRemote ? kdeLocalPublicKey : remotePublicKey,
    );
    if (Number(timestamp) > 0) {
      combined = foxy.binary.concatBase64(combined, foxy.binary.utf8Base64(String(timestamp)));
    }
    return foxy.crypto.sha256Base64(combined).slice(0, 8).toUpperCase();
  }

  function kdePacket(type, body, extra = {}) {
    return JSON.stringify({id: Date.now(), type, body, ...extra});
  }

  function kdeIdentity(targetDeviceId = '') {
    const body = {
      deviceId: kdeDeviceId,
      protocolVersion: 8,
      tcpPort: kdeTcpPort,
      deviceName: kdeProfile?.deviceName || 'Foxy',
      deviceType: 'phone',
      incomingCapabilities: ['kdeconnect.clipboard', 'kdeconnect.share.request'],
      outgoingCapabilities: ['kdeconnect.clipboard', 'kdeconnect.share.request'],
    };
    if (targetDeviceId) {
      body.targetDeviceId = targetDeviceId;
      body.targetProtocolVersion = 8;
    }
    return kdePacket('kdeconnect.identity', body);
  }

  function kdeRememberPeer(peer) {
    const id = peer.body?.deviceId;
    const port = Number(peer.body?.tcpPort);
    if (!id || id === kdeDeviceId || port < KDE_PORT_MIN || port > KDE_PORT_MAX) return null;
    const value = {deviceId: id, deviceName: peer.body.deviceName || id, host: peer.host, port, seenAt: Date.now()};
    kdePeers.set(id, value);
    while (kdePeers.size > 64) {
      const oldest = Array.from(kdePeers.values()).sort((a, b) => a.seenAt - b.seenAt)[0];
      if (!oldest) break;
      kdePeers.delete(oldest.deviceId);
    }
    return value;
  }

  async function kdeSendPair(connectionId, peer, profile, requestPair = false) {
    const t = stringsFor(foxy.locale);
    // This is the KDE Connect initiator sequence: target identity in clear,
    // TLS 1.2 with the initiator in server mode, then mutual identities.
    await foxy.lan.sendLine(connectionId, kdeIdentity(peer.deviceId));
    const savedFingerprint = foxy.storage.get(`kde.certificate.${peer.deviceId}`) || '';
    // KDE Connect's TCP initiator performs the TLS server side of the
    // mutually authenticated handshake. Keep this aligned with the AIDL
    // transport and the KDE Connect peer implementation.
    const remoteCertificate = await foxy.lan.startTls(connectionId, false, savedFingerprint);
    if (savedFingerprint && remoteCertificate.fingerprint !== savedFingerprint) throw new Error(t.peerCertificateChanged);
    await foxy.lan.sendLine(connectionId, kdeIdentity());
    const response = JSON.parse(await foxy.lan.readLine(connectionId));
    if (response.type !== 'kdeconnect.identity' || response.body?.deviceId !== peer.deviceId) {
      throw new Error(t.peerIdentityMismatch);
    }
    const fingerprint = remoteCertificate.fingerprint;
    const existingTrusted = Boolean(savedFingerprint && savedFingerprint === fingerprint);
    const state = {
      peer, fingerprint, certificate: remoteCertificate.certificate, publicKey: remoteCertificate.publicKey,
      profile, paired: existingTrusted, connectionId,
    };
    await kdeInstallConnection(state, requestPair);
    return {peer: peer.deviceName, fingerprint, waitingForApproval: !existingTrusted, connectionId};
  }

  function kdeRememberDevice(profile, peerId) {
    if (profile?.id && peerId) foxy.storage.set(`kde.device.${profile.id}`, peerId);
  }

  function kdeStatus(peerId, message) {
    foxy.storage.set(`kde.status.${peerId}`, message);
  }

  function kdeForgetConnection(connectionId) {
    const state = kdeSockets.get(connectionId);
    kdeSockets.delete(connectionId);
    if (state && kdePending(state.peer.deviceId)?.connectionId === connectionId) {
      foxy.storage.set(`kde.pending.${state.peer.deviceId}`, '');
      foxy.storage.set(`kde.approve.${state.peer.deviceId}`, '');
    }
  }

  async function kdeInstallConnection(state, requestPair = false) {
    const peerId = state.peer.deviceId;
    for (const [id, previous] of kdeSockets) {
      if (previous.peer.deviceId !== peerId) continue;
      kdeForgetConnection(id);
      foxy.lan.close(id);
    }
    kdeSockets.set(state.connectionId, state);
    // Persisted UI state is not evidence of a request on this connection.
    foxy.storage.set(`kde.pending.${peerId}`, '');
    foxy.storage.set(`kde.approve.${peerId}`, '');
    if (requestPair || foxy.storage.get('kde.requestPeer') === peerId) {
      await kdeSendPairRequest(state);
      foxy.storage.set('kde.requestPeer', '');
    } else if (state.paired) {
      kdeRememberDevice(state.profile, peerId);
      await foxy.lan.sendLine(state.connectionId, kdePacket('kdeconnect.clipsync.probe', {}));
    }
    foxy.lan.watchLines(state.connectionId);
  }

  async function kdeSendPairRequest(state) {
    const t = stringsFor(foxy.locale);
    if (!state) throw new Error(t.connectionUnavailable);
    const peerId = state.peer.deviceId;
    const timestamp = Math.floor(Date.now() / 1000);
    state.outgoingPair = true;
    foxy.storage.set(`kde.pending.${peerId}`, JSON.stringify({
      peerId, name: state.peer.deviceName, fingerprint: state.fingerprint, direction: 'outgoing',
      connectionId: state.connectionId, publicKey: state.publicKey, timestamp,
    }));
    try {
      await foxy.lan.sendLine(state.connectionId, kdePacket('kdeconnect.pair', {pair: true, timestamp}));
    } catch (error) {
      state.outgoingPair = false;
      foxy.storage.set(`kde.pending.${peerId}`, '');
      throw error;
    }
    kdeStatus(peerId, t.pairRequestSent);
    return true;
  }

  async function kdeAcceptIncoming(connectionId, remote, profile) {
    const t = stringsFor(foxy.locale);
    const identity = JSON.parse(await foxy.lan.readLine(connectionId));
    if (identity.type !== 'kdeconnect.identity') throw new Error(t.invalidKdeIdentity);
    if (identity.body?.targetDeviceId && identity.body.targetDeviceId !== kdeDeviceId) throw new Error(t.kdeIdentityWrongTarget);
    const peer = kdeRememberPeer({host: remote.host, body: identity.body});
    if (!peer) throw new Error(t.invalidKdePeer);
    if (profile.deviceId && profile.deviceId !== peer.deviceId) throw new Error(t.kdePeerNotSelected);
    foxy.storage.set('kde.peers', JSON.stringify(Array.from(kdePeers.values())));
    const savedFingerprint = foxy.storage.get(`kde.certificate.${peer.deviceId}`) || '';
    const certificate = await foxy.lan.startTls(connectionId, true, savedFingerprint);
    if (savedFingerprint && certificate.fingerprint !== savedFingerprint) throw new Error(t.peerCertificateChanged);
    await foxy.lan.sendLine(connectionId, kdeIdentity());
    const incomingIdentity = JSON.parse(await foxy.lan.readLine(connectionId));
    if (incomingIdentity.type !== 'kdeconnect.identity' || incomingIdentity.body?.deviceId !== peer.deviceId) {
      throw new Error(t.peerIdentityMismatch);
    }
    const fingerprint = certificate.fingerprint;
    const paired = Boolean(savedFingerprint && savedFingerprint === fingerprint);
    await kdeInstallConnection({
      peer, certificate: certificate.certificate, publicKey: certificate.publicKey,
      fingerprint, profile, paired, connectionId,
    });
    // A pending pairing request is recorded only when the peer actually
    // sends `kdeconnect.pair`; an incoming TCP connection alone is not proof
    // that the peer wants to pair.
    return {peer: peer.deviceName, fingerprint, incomingPairing: !paired, connectionId};
  }

  async function kdePacketReceived(connectionId, raw) {
    const t = stringsFor(foxy.locale);
    const state = kdeSockets.get(connectionId);
    if (!state) return;
    const {peer, profile} = state;
    const packet = JSON.parse(raw);
    const body = packet.body || {};
    if (packet.type === 'kdeconnect.pair' && !body.pair) {
      state.paired = false;
      foxy.storage.set(`kde.certificate.${peer.deviceId}`, '');
      foxy.lan.close(connectionId);
      kdeForgetConnection(connectionId);
      kdeStatus(peer.deviceId, t.pairRejected);
      return;
    }
    if (packet.type === 'kdeconnect.pair' && body.pair) {
      if (state.outgoingPair) {
        // The user explicitly initiated this pairing; the remote device has
        // now approved it. Match KDE Connect's client behavior and trust the
        // peer rather than waiting for a second local confirmation.
        state.paired = true;
        state.outgoingPair = false;
        foxy.storage.set(`kde.certificate.${peer.deviceId}`, state.fingerprint);
        foxy.storage.set(`kde.pending.${peer.deviceId}`, '');
        kdeRememberDevice(profile, peer.deviceId);
        kdeStatus(peer.deviceId, t.paired);
      } else {
        foxy.storage.set(`kde.pending.${peer.deviceId}`, JSON.stringify({
          peerId: peer.deviceId, name: peer.deviceName, fingerprint: state.fingerprint,
          publicKey: state.publicKey, direction: 'incoming', connectionId,
          timestamp: Number(body.timestamp || 0),
        }));
      }
      return;
    }
    if (!state.paired) return;
    if (packet.type === 'kdeconnect.clipboard' || packet.type === 'kdeconnect.clipboard.connect') {
      if (body.content) await publish(profile, body.content, foxy.crypto.sha256(body.content));
    } else if (packet.type === 'kdeconnect.share.request') {
      const port = Number(packet.payloadTransferInfo?.port);
      const length = Number(packet.payloadSize);
      if (port < 1739 || port > KDE_PORT_MAX || length < 0 || length > 20 * 1024 * 1024) return;
      const payloadConnection = await foxy.lan.connect(peer.host, port);
      const payloadCertificate = await foxy.lan.startTls(payloadConnection, true, state.fingerprint);
      if (payloadCertificate.fingerprint !== state.fingerprint) return foxy.lan.close(payloadConnection);
      const bytes = await foxy.lan.readBytes(payloadConnection, length);
      foxy.lan.close(payloadConnection);
      const filename = body.filename || 'shared-file';
      const extension = filename.toLowerCase().split('.').pop();
      const mime = ({png: 'image/png', jpg: 'image/jpeg', jpeg: 'image/jpeg', webp: 'image/webp', gif: 'image/gif'})[extension]
        || 'application/octet-stream';
      await publishMedia(profile, bytes, foxy.crypto.sha256Base64(bytes), mime, filename);
    }
  }

  async function kdeHandleEvents(events) {
    for (const event of events) {
      if (event.type === 'datagram') {
        const packet = JSON.parse(event.text);
        if (packet.type !== 'kdeconnect.identity') continue;
        const peer = kdeRememberPeer({host: event.host, body: packet.body});
        if (peer) {
          foxy.storage.set('kde.peers', JSON.stringify(Array.from(kdePeers.values())));
          if (kdeProfile && kdeProfile.deviceId === peer.deviceId) {
            await kdeMaybeConnect(kdeProfile, peer);
          }
        }
      } else if (event.type === 'accept') {
        try {
          await kdeAcceptIncoming(event.id, {host: event.host}, kdeProfile);
        } catch (error) {
          kdeForgetConnection(event.id);
          foxy.lan.close(event.id);
          throw error;
        }
      } else if (event.type === 'line') {
        await kdePacketReceived(event.id, event.text);
      } else if (event.type === 'closed' || event.type === 'error') {
        const state = kdeSockets.get(event.id);
        if (state) kdeStatus(state.peer.deviceId, event.message || stringsFor(foxy.locale).connectionDisconnected);
        kdeForgetConnection(event.id);
      }
    }
  }

  let kdeProfile = null;

  async function kdeConnect(profile, peer, requestPair = false) {
    const id = await foxy.lan.connect(peer.host, peer.port);
    try {
      return await kdeSendPair(id, peer, profile, requestPair);
    } catch (error) {
      kdeForgetConnection(id);
      foxy.lan.close(id);
      throw error;
    }
  }

  async function kdeProcessPairRequest(profile) {
    const t = stringsFor(foxy.locale);
    const requested = foxy.storage.get('kde.requestPeer');
    if (!requested || !profile) return;
    if (kdeConnecting.has(requested)) return;
    kdeConnecting.add(requested);
    try {
      const existing = Array.from(kdeSockets.values()).find(state => state.peer.deviceId === requested);
      if (existing) {
        await kdeSendPairRequest(existing);
      } else {
        const peer = kdePeers.get(requested);
        if (!peer) throw new Error(t.deviceNotDiscovered);
        await kdeConnect(profile, peer, true);
      }
    } catch (error) {
      kdeStatus(requested, format(t.pairRequestFailed, String(error.message || error)));
      throw error;
    } finally {
      if (foxy.storage.get('kde.requestPeer') === requested) foxy.storage.set('kde.requestPeer', '');
      kdeConnecting.delete(requested);
    }
  }

  async function kdeMaybeConnect(profile, peer) {
    if (!profile || profile.backend !== 'kdeconnect') return;
    if (profile.deviceId && profile.deviceId !== peer.deviceId) return;
    if (Array.from(kdeSockets.values()).some(state => state.peer.deviceId === peer.deviceId) ||
      kdeConnecting.has(peer.deviceId)) return;
    kdeConnecting.add(peer.deviceId);
    try {
      await kdeConnect(profile, peer);
    } catch (_) {
      // Discovery is periodic; a failed peer is retried on the next tick.
    } finally {
      kdeConnecting.delete(peer.deviceId);
    }
  }

  async function kdeStart(profile) {
    kdeProfile = profile;
    const identityInfo = await foxy.lan.identity();
    kdeDeviceId = identityInfo.id;
    kdeLocalPublicKey = identityInfo.publicKey || '';
    const listener = await foxy.lan.listen(KDE_PORT_MIN, KDE_PORT_MAX);
    kdeListenerId = listener.id;
    kdeTcpPort = Number(listener.port);
    const udp = await foxy.lan.udpOpen(KDE_PORT_MIN);
    kdeUdpId = udp.id;
    foxy.lan.onEvents(kdeHandleEvents);
    await kdeDiscover(profile);
  }

  async function kdeDiscover(profile, identity = kdeIdentity()) {
    if (!kdeUdpId) return;
    await foxy.lan.udpSend(kdeUdpId, 'broadcast', KDE_PORT_MIN, identity + '\n');
    if (!profile?.deviceId) return;
    const peer = kdePeers.get(profile.deviceId);
    if (peer) await kdeMaybeConnect(profile, peer);
  }

  async function kdeApprovePair(peerId, fingerprint) {
    if (!peerId || !fingerprint) return;
    foxy.storage.set(`kde.approve.${peerId}`, fingerprint);
  }

  function kdePending(peerId) {
    return JSON.parse(foxy.storage.get(`kde.pending.${peerId}`) || 'null');
  }

  function kdeBackgroundActive() {
    const heartbeat = Number(foxy.storage.get('kde.backgroundHeartbeat') || 0);
    return foxy.storage.get('kde.backgroundActive') === 'true' &&
      // Profiles may poll as slowly as once a minute. Allow missed ticks and
      // scheduler delays before deciding the foreground service is stale.
      heartbeat > 0 && Date.now() - heartbeat < 180_000;
  }

  function kdeReloadPeers() {
    try {
      JSON.parse(foxy.storage.get('kde.peers') || '[]').forEach(peer => kdePeers.set(peer.deviceId, peer));
    } catch (_) { }
  }

  async function kdeFinalizeApproved(state) {
    if (!state) return false;
    const peerId = state.peer.deviceId;
    const approval = foxy.storage.get(`kde.approve.${peerId}`);
    if (!approval || approval !== state.fingerprint) return false;
    const pending = kdePending(peerId);
    if (pending?.direction !== 'incoming' || pending.connectionId !== state.connectionId) return false;
    await foxy.lan.sendLine(state.connectionId, kdePacket('kdeconnect.pair', {pair: true}));
    state.paired = true;
    foxy.storage.set(`kde.certificate.${peerId}`, state.fingerprint);
    foxy.storage.set(`kde.approve.${peerId}`, '');
    foxy.storage.set(`kde.pending.${peerId}`, '');
    kdeRememberDevice(state.profile, peerId);
    kdeStatus(peerId, stringsFor(foxy.locale).paired);
    return true;
  }

  async function kdeUpload(profile, entry) {
    if (entry.type === 'text') {
      if (!accepts(profile, entry.text)) return;
      for (const state of kdeSockets.values()) {
        if (!state.paired) continue;
        await foxy.lan.sendLine(state.connectionId, kdePacket('kdeconnect.clipboard', {
          content: entry.text,
          timestamp: Date.now(),
        }));
      }
      return;
    }
    const bytes = await readMedia(profile, entry);
    if (!bytes) return;
    for (const state of kdeSockets.values()) {
      if (!state.paired) continue;
      const listener = await foxy.lan.serveBytes(1739, KDE_PORT_MAX, bytes, state.fingerprint);
      await foxy.lan.sendLine(state.connectionId, kdePacket('kdeconnect.share.request', {
        filename: entry.name || 'shared-file',
        lastModified: Date.now(),
      }, {payloadSize: foxy.binary.byteLength(bytes), payloadTransferInfo: {port: listener.port}}));
    }
  }

  async function kdeTick(profile) {
    foxy.storage.set('kde.backgroundHeartbeat', String(Date.now()));
    await kdeProcessPairRequest(profile);
    await kdeDiscover(profile);
    for (const state of kdeSockets.values()) {
      await kdeFinalizeApproved(state);
    }
  }

  backends.set('kdeconnect', {
    async upload(profile, entry) { await kdeUpload(profile, entry); },
    async poll(profile) { await kdeTick(profile); },
  });

  async function request(profile, path, method = 'GET', body = '', options = {}) {
    const url = `${endpointBase(profile)}${path}`;
    const result = JSON.parse(await foxy.http.request({
      url,
      method,
      credential: profile.credential,
      authUsername: options.authUsername === undefined ? profile.username : options.authUsername,
      authHeader: 'Authorization',
      authPrefix: options.authPrefix || 'Basic ',
      body,
      bodyBase64: options.bodyBase64 || '',
      responseBase64: Boolean(options.responseBase64),
      headers: { 'Content-Type': options.contentType || 'application/json; charset=utf-8' },
    }));
    if (!result.ok) throw new Error(format(stringsFor(foxy.locale).httpError, result.status));
    return result.body;
  }

  function stomp(command, headers = {}, body = '') {
    const lines = Object.keys(headers).map(key => `${key}:${headers[key]}`);
    return `${command}\n${lines.length ? `${lines.join('\n')}\n` : ''}\n${body}\0`;
  }

  function parseStomp(raw) {
    const parts = String(raw).replace(/\0+$/, '').replace(/\r\n/g, '\n').split('\n\n', 2);
    const lines = (parts[0] || '').split('\n').filter(Boolean);
    const headers = {};
    for (const line of lines.slice(1)) {
      const index = line.indexOf(':');
      if (index > 0) headers[line.slice(0, index)] = line.slice(index + 1);
    }
    return { command: lines[0] || '', headers, body: parts[1] || '' };
  }

  async function clipLogin(profile) {
    const t = stringsFor(foxy.locale);
      const page = JSON.parse(await foxy.http.request({ url: `${endpointBase(profile)}/login`, method: 'GET' }));
    if (!page.ok) throw new Error(format(t.httpError, page.status));
    const csrf = (page.body.match(/name=["']_csrf["'][^>]*value=["']([^"']+)/i) || [])[1];
    const passwordHash = foxy.crypto.sha3_512Secret(profile.credential);
    const form = `username=${encodeURIComponent(profile.username)}&password=${encodeURIComponent(passwordHash)}` +
      (csrf ? `&_csrf=${encodeURIComponent(csrf)}` : '');
      const response = JSON.parse(await foxy.http.request({
      url: `${endpointBase(profile)}/login`, method: 'POST', body: form,
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    }));
    if (!response.ok || /bad credentials/i.test(response.body)) throw new Error(t.loginRejected);
    if (profile.cipher) {
      derivedKeys.set(profile.id, foxy.crypto.derivePbkdf2(
        profile.credential, foxy.binary.utf8Base64(''), profile.rounds, 256, profile.username, profile.salt,
      ));
    }
  }

  async function connectClip(profile) {
    const pending = clipConnecting.get(profile.id);
    if (pending) return pending;
    if (sockets.has(profile.id) && clipReady.has(profile.id)) return clipReady.get(profile.id).promise;
    const operation = (async () => {
      await clipLogin(profile);
      const wsUrl = endpointBase(profile).replace(/^http:/, 'ws:').replace(/^https:/, 'wss:') + '/clipsocket';
      // ClipCascade authenticates the WebSocket with the session cookie
      // established by clipLogin; do not expose the raw password as a token.
      const id = foxy.websocket.connect(wsUrl, '', 'Authorization', 'Bearer ', '{}');
      sockets.set(profile.id, id);
      let resolveReady;
      let rejectReady;
      const ready = new Promise((resolve, reject) => { resolveReady = resolve; rejectReady = reject; });
      clipReady.set(profile.id, {id, promise: ready, resolve: resolveReady, reject: rejectReady});
      try {
        await foxy.websocket.waitOpen(id);
        foxy.websocket.send(id, stomp('CONNECT', { 'accept-version': '1.1', host: 'localhost' }));
        await Promise.race([
          ready,
          (async () => {
            for (let attempt = 0; attempt < 10; attempt++) await foxy.timing.sleep(1000);
            throw new Error(stringsFor(foxy.locale).clipcascadeHandshakeTimeout);
          })(),
        ]);
        return id;
      } catch (error) {
        sockets.delete(profile.id);
        clipReady.delete(profile.id);
        foxy.websocket.close(id);
        throw error;
      }
    })();
    clipConnecting.set(profile.id, operation);
    operation.then(() => clipConnecting.delete(profile.id), () => clipConnecting.delete(profile.id));
    return operation;
  }

  function signalRUrl(profile) {
    return endpointBase(profile).replace(/^http:/, 'ws:').replace(/^https:/, 'wss:') + '/SyncClipboardHub';
  }

  async function connectSignalR(profile) {
    const current = signalRSockets.get(profile.id);
    if (current) return current.id;
    const pending = signalRConnecting.get(profile.id);
    if (pending) return pending;
    const operation = (async () => {
      const negotiateBody = await request(profile, '/SyncClipboardHub/negotiate?negotiateVersion=1', 'POST', '', {
        contentType: 'application/json',
        authUsername: profile.username,
        authPrefix: 'Basic ',
      });
      const negotiate = JSON.parse(negotiateBody || '{}');
      const connectionToken = negotiate.connectionToken || negotiate.connectionId;
      if (!connectionToken) throw new Error(stringsFor(foxy.locale).signalRHandshakeFailed);
      const negotiatedUrl = (negotiate.url || signalRUrl(profile))
        .replace(/^http:/, 'ws:').replace(/^https:/, 'wss:');
      const accessToken = negotiate.accessToken || '';
      const query = `id=${encodeURIComponent(connectionToken)}${accessToken ? `&access_token=${encodeURIComponent(accessToken)}` : ''}`;
      const id = foxy.websocket.connect(
        `${negotiatedUrl}${negotiatedUrl.includes('?') ? '&' : '?'}${query}`,
        profile.credential,
        'Authorization',
        'Bearer ',
        '{}',
        profile.credential ? profile.username : null,
      );
      signalRSockets.set(profile.id, {id, handshaken: false});
      try {
        await foxy.websocket.waitOpen(id);
        foxy.websocket.send(id, JSON.stringify({protocol: 'json', version: 1}) + '\u001e');
        return id;
      } catch (error) {
        signalRSockets.delete(profile.id);
        foxy.websocket.close(id);
        throw error;
      }
    })();
    signalRConnecting.set(profile.id, operation);
    operation.then(() => signalRConnecting.delete(profile.id), () => signalRConnecting.delete(profile.id));
    return operation;
  }

  async function receiveSignalR(profile, raw) {
    for (const record of String(raw).split('\u001e').filter(Boolean)) {
      let message;
      try { message = JSON.parse(record); } catch (_) { continue; }
      const state = signalRSockets.get(profile.id);
      if (!state) return;
      if (!state.handshaken && !message.type) {
        state.handshaken = true;
        continue;
      }
      if (message.type === 1 && message.target === 'RemoteProfileChanged') {
        const value = Array.isArray(message.arguments) ? message.arguments[0] : null;
        if (value) await receiveSyncClipboardValue(profile, value);
      } else if (message.type === 3) {
        foxy.websocket.close(state.id);
        return;
      }
    }
  }

  async function receiveClip(profile, payload) {
    let text = payload.payload;
    const key = derivedKeys.get(profile.id);
    if (profile.cipher && key) {
      const encrypted = JSON.parse(text);
      text = foxy.binary.base64Utf8(foxy.crypto.aesGcmDecrypt(
        key, encrypted.nonce, encrypted.ciphertext, encrypted.tag,
      ));
    }
    if (payload.type === 'text' && text) {
      await publish(profile, text, foxy.crypto.sha256(text));
    } else if (payload.type === 'image' && text) {
      await publishMedia(profile, text, payload.id || foxy.crypto.sha256Base64(text), 'image/*', payload.filename || 'remote-image');
    } else if (payload.type === 'files' && text) {
      const files = JSON.parse(text);
      for (const name of Object.keys(files)) {
        await publishMedia(profile, files[name], foxy.crypto.sha256Base64(files[name]), 'application/octet-stream', name);
      }
    }
  }

  foxy.websocket.onMessage(async (id, raw) => {
    const signalProfile = profiles.find(value => signalRSockets.get(value.id)?.id === id);
    if (signalProfile) {
      await receiveSignalR(signalProfile, raw).catch(() => {
        const state = signalRSockets.get(signalProfile.id);
        signalRSockets.delete(signalProfile.id);
        if (state) foxy.websocket.close(state.id);
      });
      return;
    }
    const profile = profiles.find(value => sockets.get(value.id) === id);
    if (!profile) return;
    const frame = parseStomp(raw);
    if (frame.command === 'CONNECTED') {
      foxy.websocket.send(id, stomp('SUBSCRIBE', { id: 'clipboard-sync', destination: '/user/queue/cliptext' }));
      const ready = clipReady.get(profile.id);
      if (ready?.id === id) ready.resolve(id);
    } else if (frame.command === 'MESSAGE') {
      try { await receiveClip(profile, JSON.parse(frame.body)); } catch (_) { }
    } else if (frame.command === 'ERROR') {
      sockets.delete(profile.id);
      foxy.websocket.close(id);
    }
  });

  foxy.websocket.onClose(id => {
    for (const [profileId, socketId] of sockets.entries()) {
      if (socketId === id) {
        sockets.delete(profileId);
        clipReady.get(profileId)?.reject(new Error(stringsFor(foxy.locale).clipcascadeClosed));
        clipReady.delete(profileId);
      }
    }
    for (const [profileId, state] of signalRSockets.entries()) {
      if (state.id === id) signalRSockets.delete(profileId);
    }
  });
  foxy.websocket.onError(id => {
    for (const [profileId, socketId] of sockets.entries()) {
      if (socketId === id) sockets.delete(profileId);
    }
    for (const [profileId, state] of signalRSockets.entries()) {
      if (state.id === id) signalRSockets.delete(profileId);
    }
  });

  function accepts(profile, text) {
    const length = Array.from(text).length;
    return (!profile.minText || length >= profile.minText) && (!profile.maxText || length <= profile.maxText);
  }

  function acceptsMedia(profile, entry) {
    if (!entry || !entry.name) return true;
    const extension = entry.name.includes('.') ? entry.name.slice(entry.name.lastIndexOf('.') + 1).toLowerCase() : '';
    return !extension || !profile.blockedExtensions.includes(extension);
  }

  async function readMedia(profile, entry) {
    if (!acceptsMedia(profile, entry)) return null;
    const bytes = await foxy.clipboard.readMedia(entry.uri);
    if (profile.maxMediaBytes && foxy.binary.byteLength(bytes) > profile.maxMediaBytes) return null;
    return bytes;
  }

  function publish(profile, text, revision) {
    if (!text || !accepts(profile, text) || lastRemoteText.get(profile.id) === text) return;
    if (deletedRemoteText.get(profile.id) === text || deletedRemoteHash.get(profile.id) === foxy.crypto.sha256(text)) return;
    lastLocalText.delete(profile.id);
    lastRemote.set(profile.id, revision);
    lastRemoteText.set(profile.id, text);
    foxy.storage.set(`lastRemote.${profile.id}`, revision);
    if (text.length <= 16 * 1024) foxy.storage.set(`lastRemoteText.${profile.id}`, text);
    deletedRemoteText.delete(profile.id);
    deletedRemoteHash.delete(profile.id);
    foxy.storage.set(`deletedRemote.${profile.id}`, '');
    return foxy.clipboard.publishText(text);
  }

  function handleRemoteDeleted(text) {
    if (!text) return;
    for (const profile of profiles) {
      if (lastRemoteText.get(profile.id) === text) {
        deletedRemoteText.set(profile.id, text);
        deletedRemoteHash.set(profile.id, foxy.crypto.sha256(text));
        foxy.storage.set(`deletedRemote.${profile.id}`, foxy.crypto.sha256(text));
        lastRemote.delete(profile.id);
        lastRemoteText.delete(profile.id);
        foxy.storage.set(`lastRemote.${profile.id}`, '');
        foxy.storage.set(`lastRemoteText.${profile.id}`, '');
      }
    }
  }

  function receiveSyncClipboardValue(profile, value) {
    const text = value.Text || value.text || value.Clipboard || value.value || '';
    const hasData = Boolean(value.HasData || value.hasData);
    if (!hasData && text) {
      const revision = value.Hash || value.hash || foxy.crypto.sha256(text);
      if (isRecentLocalEcho(profile, text)) {
        lastRemote.set(profile.id, revision);
        lastRemoteText.set(profile.id, text);
        foxy.storage.set(`lastRemote.${profile.id}`, revision);
        foxy.storage.set(`lastRemoteText.${profile.id}`, text.slice(0, 16 * 1024));
      } else {
        return publish(profile, text, revision);
      }
    } else if (hasData) {
      const name = value.DataName || value.dataName || value.text;
      if (!name) return;
      return request(profile, `/file/${encodeURIComponent(name)}`, 'GET', '', {responseBase64: true})
        .then(bytes => publishMedia(profile, bytes,
          value.TransferDataHash || value.transferDataHash || value.Hash || value.hash || name,
          String(value.Type || value.type || '').toLowerCase() === 'image' ? 'image/*' : 'application/octet-stream',
          name));
    }
    return undefined;
  }

  function recordLocalText(profile, text) {
    lastLocalText.set(profile.id, {text, at: Date.now()});
  }

  function isRecentLocalEcho(profile, text) {
    const value = lastLocalText.get(profile.id);
    if (!value) return false;
    if (Date.now() - value.at > LOCAL_ECHO_WINDOW_MS) {
      lastLocalText.delete(profile.id);
      return false;
    }
    return value.text === text;
  }

  function publishMedia(profile, bytes, revision, mimeType, name) {
    const extension = String(name || '').split('.').pop().toLowerCase();
    if (!bytes || (name && profile.blockedExtensions.includes(extension)) ||
      (profile.maxMediaBytes && foxy.binary.byteLength(bytes) > profile.maxMediaBytes) ||
      lastRemoteMedia.get(profile.id) === revision) return;
    lastRemoteMedia.set(profile.id, revision);
    lastRemoteMediaHash.set(profile.id, foxy.crypto.sha256Base64(bytes));
    foxy.storage.set(`lastRemoteMedia.${profile.id}`, revision);
    return foxy.clipboard.publishMedia(bytes, mimeType, name);
  }

  backends.set('syncclipboard', {
    async upload(profile, entry) {
      if (entry.type === 'text') {
        if (!accepts(profile, entry.text)) return;
        recordLocalText(profile, entry.text);
        const hash = foxy.crypto.sha256(entry.text);
        await request(profile, '/SyncClipboard.json', 'PUT', JSON.stringify({
          type: 'Text', text: entry.text, hash, hasData: false, size: entry.text.length,
        }));
        signalRPendingEchoes.set(profile.id, {hash, expiresAt: Date.now() + 30_000});
      } else if (entry.uri) {
        const bytes = await readMedia(profile, entry);
        if (!bytes) return;
        const transferHash = foxy.crypto.sha256Base64(bytes);
        const name = entry.name || 'clipboard-media';
        const hash = foxy.crypto.sha256(`${name}|${transferHash.toUpperCase()}`);
        await request(profile, `/file/${encodeURIComponent(name)}`, 'PUT', '', {
          bodyBase64: bytes, contentType: entry.mimeType || 'application/octet-stream',
        });
        await request(profile, '/SyncClipboard.json', 'PUT', JSON.stringify({
          type: entry.type === 'image' ? 'Image' : 'File', text: name, hash,
          dataName: name, hasData: true, size: foxy.binary.byteLength(bytes), transferDataHash: transferHash,
        }));
      }
    },
    async poll(profile) {
      await connectSignalR(profile).catch(() => undefined);
      const raw = await request(profile, '/SyncClipboard.json');
      const value = JSON.parse(raw || '{}');
      const text = value.Text || value.text || value.Clipboard || value.value || '';
      const hasData = Boolean(value.HasData || value.hasData);
      if (!hasData && text && accepts(profile, text)) {
        const revision = value.Hash || value.hash || foxy.crypto.sha256(text);
        const pending = signalRPendingEchoes.get(profile.id);
        if (pending && pending.expiresAt < Date.now()) signalRPendingEchoes.delete(profile.id);
        if (pending?.hash === revision || isRecentLocalEcho(profile, text)) {
          signalRPendingEchoes.delete(profile.id);
          lastRemote.set(profile.id, revision);
          lastRemoteText.set(profile.id, text);
          foxy.storage.set(`lastRemote.${profile.id}`, revision);
          foxy.storage.set(`lastRemoteText.${profile.id}`, text.slice(0, 16 * 1024));
        } else {
          await publish(profile, text, revision);
        }
      } else if (hasData) {
        const name = value.DataName || value.dataName || value.text;
        if (!name) return;
        const bytes = await request(profile, `/file/${encodeURIComponent(name)}`, 'GET', '', { responseBase64: true });
        const mime = String(value.Type || value.type || '').toLowerCase() === 'image' ? 'image/*' : 'application/octet-stream';
        const revision = value.TransferDataHash || value.transferDataHash || value.Hash || value.hash || name;
        await publishMedia(profile, bytes, revision, mime, name);
      }
    },
  });

  backends.set('oneclip', {
    async upload(profile, entry) {
      if (entry.type === 'text') {
        if (!accepts(profile, entry.text)) return;
        recordLocalText(profile, entry.text);
        await request(profile, '/api/upload', 'PUT', JSON.stringify({ text: entry.text }));
      } else if (entry.uri) {
        const bytes = await readMedia(profile, entry);
        if (!bytes) return;
        await request(profile, '/api/upload-image', 'PUT', JSON.stringify({ image: bytes }));
      }
    },
    async poll(profile) {
      const raw = await request(profile, '/api/current');
      const value = JSON.parse(raw || '{}');
      if (value.hasImage) {
        const bytes = await request(profile, `/api/image/${encodeURIComponent(value.id)}`, 'GET', '', { responseBase64: true });
        await publishMedia(profile, bytes, value.id || foxy.crypto.sha256Base64(bytes), 'image/png', `oneclip-${value.id}.png`);
        return;
      }
      const text = value.text || '';
      if (!text || !accepts(profile, text)) return;
      const revision = value.id || foxy.crypto.sha256(text);
      if (isRecentLocalEcho(profile, text)) return;
      await publish(profile, text, revision);
    },
  });

  backends.set('clipcascade', {
    async upload(profile, entry) {
      if (entry.type === 'text' && !accepts(profile, entry.text)) return;
      if (entry.type !== 'text' && !entry.uri) return;
      await connectClip(profile);
      const key = derivedKeys.get(profile.id);
      const filename = entry.name || 'clipboard-media';
      let payload = entry.type === 'text' ? entry.text : await readMedia(profile, entry);
      if (!payload) return;
      if (entry.type === 'file') payload = JSON.stringify({ [filename]: payload });
      if (profile.cipher && key) {
        payload = JSON.stringify(JSON.parse(foxy.crypto.aesGcmEncrypt(key, foxy.binary.utf8Base64(payload), '', 16)));
      }
      const type = entry.type === 'text' ? 'text' : entry.type === 'image' ? 'image' : 'files';
      const body = type === 'text' ? { payload, type } : { payload, type, filename };
      const socketId = sockets.get(profile.id);
      if (!socketId) throw new Error(stringsFor(foxy.locale).clipcascadeDisconnected);
      foxy.websocket.send(socketId, stomp('SEND', { destination: '/app/cliptext' }, JSON.stringify(body)));
    },
    async poll(profile) { await connectClip(profile); },
  });

  foxy.plugin.register({
    id: 'foxy.clipboard.sync',
    name: stringsFor(foxy.locale).name,
    names: localizedLabel('name'),
    version: '1.0.0',
    hosts: [],
    features: [],
    configure(ui, locale) {
      const t = stringsFor(locale || foxy.locale);
      const profileOptions = Array.from({length: PROFILE_COUNT}, (_, index) => {
        const slot = index + 1;
        return { value: `profile${slot}`, label: format(t.defaultProfileName, slot), labelKey: `profile${slot}_name` };
      });
      ui.select('profileEditor', t.profileEditor, profileOptions, 'profile1');
      ui.switch('screenshots', t.screenshots, false);
      for (let slot = 1; slot <= PROFILE_COUNT; slot++) {
        const p = `profile${slot}_`;
        const selected = { key: 'profileEditor', value: `profile${slot}` };
        const active = { key: `${p}enabled`, value: 'true' };
        const visible = backend => ({ all: [selected, active, ...(backend ? [{ key: `${p}backend`, value: backend }] : [])] });
        ui.text(
          `${p}name`,
          t.profileName,
          slot === 1 ? format(t.defaultProfileName, 1) : '',
          { visibleWhen: selected },
        );
        ui.switch(`${p}enabled`, t.profileEnabled, slot === 1, { visibleWhen: selected });
        ui.select(`${p}backend`, t.backend, [
          { label: 'SyncClipboard', value: 'syncclipboard' },
          { label: 'OneClip', value: 'oneclip' },
          { label: 'ClipCascade', value: 'clipcascade' },
          { label: 'KDE Connect', value: 'kdeconnect' },
        ], 'syncclipboard', {
          description: t.backendKdeSingle,
          visibleWhen: visible(),
        });
        ui.text(`${p}endpoint`, t.endpoint, '', { visibleWhen: { all: [selected, active, { key: `${p}backend`, value: 'syncclipboard' }] } });
        ui.text(`${p}endpointOneClip`, t.endpointOneClip, '', { visibleWhen: { all: [selected, active, { key: `${p}backend`, value: 'oneclip' }] } });
        ui.text(`${p}endpointClipCascade`, t.endpointClipCascade, '', { visibleWhen: { all: [selected, active, { key: `${p}backend`, value: 'clipcascade' }] } });
        ui.text(`${p}deviceName`, t.deviceName, 'Foxy', { visibleWhen: visible('kdeconnect') });
        const credentials = {
          all: [selected, active],
          any: [
            { key: `${p}backend`, value: 'syncclipboard' },
            { key: `${p}backend`, value: 'oneclip' },
            { key: `${p}backend`, value: 'clipcascade' },
          ],
        };
        ui.text(`${p}username`, t.username, '', { visibleWhen: credentials });
        ui.secret(`${p}password`, t.password, { visibleWhen: credentials });
        ui.number(`${p}interval`, t.interval, '10', { visibleWhen: visible() });
        ui.number(`${p}minText`, t.minText, '0', {
          description: t.minTextDescription,
          visibleWhen: visible(),
        });
        ui.number(`${p}maxText`, t.maxText, '0', {
          description: t.maxTextDescription,
          visibleWhen: visible(),
        });
        ui.number(`${p}maxMediaMb`, t.maxMediaMb, '0', {
          description: t.maxMediaMbDescription,
          visibleWhen: visible(),
        });
        ui.text(`${p}blockedExtensions`, t.blockedExtensions, '', { visibleWhen: visible() });
        ui.text(`${p}salt`, t.salt, '', { visibleWhen: visible('clipcascade') });
        ui.number(`${p}rounds`, t.rounds, '664937', { visibleWhen: visible('clipcascade') });
        ui.switch(`${p}cipher`, t.cipher, true, { visibleWhen: visible('clipcascade') });
      }
    },
  });

  foxy.clipboardSync.register({
    id: 'default',
    label: stringsFor(foxy.locale).clipboardSyncLabel,
    labels: localizedLabel('clipboardSyncLabel'),
    permissions: ['clipboard.read', 'clipboard.write', 'network.request', 'network.lan', 'media.read'],
    endpointSettings: Array.from({length: PROFILE_COUNT}, (_, index) => {
      const p = `profile${index + 1}_`;
      const active = { key: `${p}enabled`, value: 'true' };
      return [
        { key: `${p}endpoint`, activeWhen: { all: [active, { key: `${p}backend`, value: 'syncclipboard' }] } },
        { key: `${p}endpointOneClip`, activeWhen: { all: [active, { key: `${p}backend`, value: 'oneclip' }] } },
        { key: `${p}endpointClipCascade`, activeWhen: { all: [active, { key: `${p}backend`, value: 'clipcascade' }] } },
      ];
    }).flat(),
    async onStart(context) {
      const t = stringsFor(foxy.locale);
      foxy.storage.set('kde.backgroundActive', 'false');
      foxy.storage.set('kde.backgroundHeartbeat', '');
      profiles = [];
      for (let slot = 1; slot <= PROFILE_COUNT; slot++) {
        const profile = profileFrom(context.settings || {}, slot, context.configuredSecrets || []);
        if (profile) profiles.push(profile);
      }
      if (!profiles.length) throw new Error(t.noProfiles);
      const kdeProfiles = profiles.filter(profile => profile.backend === 'kdeconnect');
      if (kdeProfiles.length > 1) throw new Error(t.multipleKdeProfiles);
      kdePeers.clear();
      try {
        JSON.parse(foxy.storage.get('kde.peers') || '[]').forEach(peer => kdePeers.set(peer.deviceId, peer));
      } catch (_) { }
      foxy.lan.onEvents(kdeHandleEvents);
      const kdeProfileActive = kdeProfiles[0];
      if (kdeProfileActive) {
        kdeProfileActive.deviceId = kdeProfileActive.deviceId ||
          foxy.storage.get(`kde.device.${kdeProfileActive.id}`) || '';
        await kdeStart(kdeProfileActive);
        foxy.storage.set('kde.backgroundActive', 'true');
        foxy.storage.set('kde.backgroundHeartbeat', String(Date.now()));
      }
      profiles.forEach(profile => {
        const revision = foxy.storage.get(`lastRemote.${profile.id}`);
        if (revision) lastRemote.set(profile.id, revision);
        const text = foxy.storage.get(`lastRemoteText.${profile.id}`);
        if (text) lastRemoteText.set(profile.id, text);
      const media = foxy.storage.get(`lastRemoteMedia.${profile.id}`);
      if (media) lastRemoteMedia.set(profile.id, media);
      const deleted = foxy.storage.get(`deletedRemote.${profile.id}`);
      if (deleted) deletedRemoteHash.set(profile.id, deleted);
    });
      handledScreenshots = JSON.parse(foxy.storage.get('handledScreenshots') || '[]');
      screenshotsEnabled = context.settings?.screenshots === 'true' && profiles.some(profile => profile.backend === 'syncclipboard');
      if (screenshotsEnabled) {
        mediaWatchActive = await foxy.media.watchImages();
        foxy.media.onEvents(handleMediaEvents);
      }
      await Promise.allSettled(profiles.map(profile => enqueue(profile, () => backends.get(profile.backend).poll(profile))));
      const every = Math.min(...profiles.map(profile => profile.interval)) * 1000;
      intervalHandle = foxy.background.every(every);
    },
    async onLocalEntry(entry) {
      if (entry.type === 'text' && !entry.text) return;
      if (entry.type !== 'text' && !entry.uri) return;
      const entryKey = entry.type === 'text' ? `text:${entry.text}` : `media:${entry.uri}`;
      const previous = lastLocalEntry.get(entryKey);
      if (previous && Date.now() - previous < 2000) return;
      lastLocalEntry.set(entryKey, Date.now());
      if (entry.type !== 'text') {
        const bytes = await foxy.clipboard.readMedia(entry.uri).catch(() => '');
        const hash = bytes ? foxy.crypto.sha256Base64(bytes) : '';
        if (hash && Array.from(lastRemoteMediaHash.values()).includes(hash)) return;
      }
      await Promise.allSettled(profiles.map(profile => enqueue(
        profile,
        () => backends.get(profile.backend).upload(profile, entry),
      )));
    },
    async onTick() {
      await Promise.allSettled(profiles.map(profile => enqueue(
        profile,
        () => backends.get(profile.backend).poll(profile),
      )));
    },
    async onStop() {
      if (intervalHandle) foxy.background.cancel(intervalHandle);
      intervalHandle = null;
      profiles = [];
      lastRemote.clear();
      lastRemoteText.clear();
      lastRemoteMedia.clear();
      profileQueues.clear();
      lastLocalText.clear();
      lastLocalEntry.clear();
      lastRemoteMediaHash.clear();
      sockets.forEach(id => foxy.websocket.close(id));
      sockets.clear();
      signalRSockets.forEach(state => foxy.websocket.close(state.id));
      signalRSockets.clear();
      signalRConnecting.clear();
      signalRPendingEchoes.clear();
      clipConnecting.clear();
      clipReady.clear();
      deletedRemoteText.clear();
      deletedRemoteHash.clear();
      kdeDiscoverHandle = null;
      kdeConnecting.clear();
      if (kdeUdpId) foxy.lan.close(kdeUdpId);
      if (kdeListenerId) foxy.lan.close(kdeListenerId);
      kdeUdpId = '';
      kdeListenerId = '';
      kdeSockets.forEach((_, id) => foxy.lan.close(id));
      kdeSockets.clear();
      kdeProfile = null;
      foxy.storage.set('kde.backgroundActive', 'false');
      foxy.storage.set('kde.backgroundHeartbeat', '');
      if (mediaWatchActive) foxy.media.close();
      mediaWatchActive = false;
      screenshotsEnabled = false;
      derivedKeys.clear();
    },
    async onRemoteDeleted(text) { handleRemoteDeleted(text); },
  });

  async function handleMediaEvents(events) {
    if (!screenshotsEnabled) return;
    for (const event of events) {
      if (event.type !== 'image') continue;
      const name = String(event.displayName || '').toLowerCase();
      const age = Date.now() - Number(event.timestamp || 0);
      if (age < -30_000 || age > 120_000 || !String(event.mimeType || '').startsWith('image/') ||
        !(name.includes('screenshot') || name.includes('截图') || name.includes('截屏'))) continue;
      const key = `${event.uri}|${event.timestamp}`;
      if (handledScreenshots.includes(key)) continue;
      handledScreenshots.push(key);
      handledScreenshots = handledScreenshots.slice(-256);
      foxy.storage.set('handledScreenshots', JSON.stringify(handledScreenshots));
      try {
        const bytes = await foxy.clipboard.readMedia(event.uri);
        await foxy.clipboard.publishLocalMedia(bytes, event.mimeType, event.displayName || 'screenshot.png');
      } catch (_) { }
    }
  }

  foxy.app.register({
    id: 'clipboard-sync-check',
    label: stringsFor(foxy.locale).testAppLabel,
    labels: localizedLabel('testAppLabel'),
    permissions: ['clipboard.write', 'network.request', 'credentials.list'],
    async onOpen(context) {
      const t = stringsFor(foxy.locale);
      const settings = context.settings || {};
      const selected = Array.from({length: PROFILE_COUNT}, (_, index) => index + 1)
        .map(slot => profileFrom(settings, slot, context.configuredSecrets || [])).filter(Boolean);
      if (!selected.length) return { dialog: { title: t.testDialogTitle, message: t.noProfilesMessage, buttons: [{ id: 'close', label: t.close }] } };
      const results = await Promise.all(selected.map(async profile => {
        try {
          await backends.get(profile.backend).poll(profile);
          return format(t.connectionSuccess, profile.name);
        } catch (error) {
          return `${profile.name}: ${String(error.message || error)}`;
        }
      }));
      return { dialog: { title: t.connectionStatusTitle, message: results.join('\n'), buttons: [{ id: 'close', label: t.done }] } };
    },
  });

  foxy.app.register({
    id: 'clipboard-sync-kdeconnect',
    label: stringsFor(foxy.locale).kdeAppLabel,
    labels: localizedLabel('kdeAppLabel'),
    permissions: ['network.lan', 'background.task'],
    async onOpen(context) {
      const t = stringsFor(foxy.locale);
      if (!kdeProfile) {
        const settings = context.settings || {};
        const configuredSecrets = context.configuredSecrets || [];
        const configured = Array.from({length: PROFILE_COUNT}, (_, index) => index + 1)
          .map(slot => profileFrom(settings, slot, configuredSecrets))
          .find(profile => profile?.backend === 'kdeconnect');
        if (!configured) {
          return {dialog: {title: 'KDE Connect', message: t.kdeProfileMissing, buttons: [{id: 'close', label: t.close}]}};
        }
        kdePeers.clear();
        try {
          JSON.parse(foxy.storage.get('kde.peers') || '[]').forEach(peer => kdePeers.set(peer.deviceId, peer));
        } catch (_) { }
        configured.deviceId = configured.deviceId ||
          foxy.storage.get(`kde.device.${configured.id}`) || '';
        kdeProfile = configured;
        // The background provider owns the fixed KDE Connect ports when it
        // is active. The tool then reads its persisted peers and sends match
        // requests through shared storage instead of opening a second socket.
        if (!kdeBackgroundActive()) {
          await kdeStart(configured);
        }
      }
      const backgroundActive = kdeBackgroundActive();
      if (!kdeLocalPublicKey) {
        const localIdentity = await foxy.lan.identity().catch(() => null);
        if (localIdentity) {
          kdeDeviceId = localIdentity.id;
          kdeLocalPublicKey = localIdentity.publicKey || '';
        }
      }
      const event = context.event || 'open';
      if (event.startsWith('pair_')) {
        const peerId = event.slice(5);
        if (!backgroundActive) {
          return {dialog: {
            title: t.kdePairUnavailableTitle,
            message: t.kdePairProviderRequired,
            buttons: [{id: 'close', label: t.close}],
          }};
        }
        foxy.storage.set(`kde.requestPeer`, peerId);
        kdeRememberDevice(kdeProfile, peerId);
        if (!foxy.background.wake()) {
          foxy.storage.set('kde.requestPeer', '');
          return {dialog: {
            title: t.kdePairFailedTitle,
            message: t.kdePairServiceStopped,
            buttons: [{id: 'close', label: t.close}],
          }};
        }
        return {dialog: {title: 'KDE Connect', message: t.kdePairSending, buttons: [{id: 'close', label: t.close}]}};
      }
      if (event === 'discover') {
        foxy.storage.set('kde.discoverRequested', 'true');
        await kdeDiscover(kdeProfile);
        kdeReloadPeers();
        const peers = Array.from(kdePeers.values());
        return {dialog: {title: t.kdeDevicesTitle, message: peers.length
          ? peers.map(peer => `${peer.deviceName} (${peer.host})`).join('\n')
          : t.kdeNoDevicesPrompt,
          buttons: [
            {id: 'discover', label: t.kdeDiscoverAgain},
            ...peers.map(peer => ({id: `pair_${peer.deviceId}`, label: format(t.kdePairDevice, peer.deviceName)})),
            {id: 'close', label: t.close},
          ]}};
      }
      if (event.startsWith('approve_')) {
        const peerId = event.slice(8);
        const pending = JSON.parse(foxy.storage.get(`kde.pending.${peerId}`) || 'null');
        if (pending?.direction === 'incoming') {
          foxy.storage.set(`kde.approve.${peerId}`, pending.fingerprint);
          if (!backgroundActive && pending.connectionId) {
            await kdeFinalizeApproved(kdeSockets.get(pending.connectionId));
          }
          const code = kdeVerificationKey(pending.publicKey, pending.timestamp) ||
            pending.fingerprint.slice(0, 8).toUpperCase();
          return {dialog: {title: t.kdePairingTitle, message: format(t.kdePairAccepted, pending.name, code), buttons: [{id: 'close', label: t.done}]}};
        }
      }
      const peers = JSON.parse(foxy.storage.get('kde.peers') || '[]');
      const pending = [];
      for (const peer of peers) {
        const item = JSON.parse(foxy.storage.get(`kde.pending.${peer.deviceId}`) || 'null');
        if (item) pending.push(item);
      }
      const buttons = [
        {id: 'discover', label: t.kdeDiscoverDevices},
        ...peers.map(peer => ({id: `pair_${peer.deviceId}`, label: format(t.kdePairDevice, peer.deviceName)})),
      ];
      pending.filter(item => item.direction === 'incoming').forEach(item => {
        const code = kdeVerificationKey(item.publicKey, item.timestamp) ||
          item.fingerprint.slice(0, 8).toUpperCase();
        buttons.push({id: `approve_${item.peerId}`, label: format(t.kdeAcceptDevice, item.name, code)});
      });
      buttons.push({id: 'close', label: t.close});
      const message = peers.length
        ? peers.map(peer => `${peer.deviceName} (${peer.host})`).join('\n')
        : t.kdeNoDevices;
      return {dialog: {title: t.kdeDevicesTitle, message, buttons}};
    },
  });
})();
