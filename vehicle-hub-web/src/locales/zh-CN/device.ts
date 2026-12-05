/** 设备数据：会话、多媒体、能耗记录、驾驶员事件 */
export default {
  filter: {
    start: '开始',
    end: '结束',
  },
  event: {
    action: '动作',
    readResult: '读卡结果',
    driver: '驾驶员',
    cardTime: '插拔卡时间',
    clockIn: '插卡上班',
    clockOut: '拔卡下班',
    readOk: '成功',
    readFailed: '失败（{code}）',
  },
  receivedAt: '接收时间',
  energy: {
    vinTerminal: 'VIN / 终端',
    command: '命令',
    collectedAt: '采集时间',
  },
  media: {
    hint: '终端上传的照片、录音、录像（0x0801），拍照指令的结果也在这里',
    thumbnails: '缩略图',
    list: '列表',
    empty: '暂无多媒体',
    mediaId: '多媒体 ID',
    format: '格式',
    event: '事件',
    channel: '通道',
    location: '位置',
    clickDownload: '{type} · 点击下载',
    eventCode: '事件 {code}',
    channelEvent: '通道 {channel} · {event}',
  },
  session: {
    keyword: '终端号 / 车牌 / 地址',
    remoteAddress: '终端地址',
    node: '接入节点',
    connectedAt: '连接时间',
    lastActive: '最后活跃',
  },
}
