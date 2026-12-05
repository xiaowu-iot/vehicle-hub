/** Device data: sessions, media files, energy records, driver events */
export default {
  filter: {
    start: 'Start',
    end: 'End',
  },
  event: {
    action: 'Action',
    readResult: 'Card read result',
    driver: 'Driver',
    cardTime: 'Card event time',
    clockIn: 'Clock in (card inserted)',
    clockOut: 'Clock out (card removed)',
    readOk: 'Success',
    readFailed: 'Failed ({code})',
  },
  receivedAt: 'Received at',
  energy: {
    vinTerminal: 'VIN / terminal',
    command: 'Command',
    collectedAt: 'Collected at',
  },
  media: {
    hint: 'Photos, audio and video uploaded by terminals (0x0801); results of capture commands also appear here',
    thumbnails: 'Thumbnails',
    list: 'List',
    empty: 'No media',
    mediaId: 'Media ID',
    format: 'Format',
    event: 'Event',
    channel: 'Channel',
    location: 'Location',
    clickDownload: '{type} · click to download',
    eventCode: 'Event {code}',
    channelEvent: 'Channel {channel} · {event}',
  },
  session: {
    keyword: 'Terminal No. / plate / address',
    remoteAddress: 'Terminal address',
    node: 'Access node',
    connectedAt: 'Connected at',
    lastActive: 'Last active',
  },
}
