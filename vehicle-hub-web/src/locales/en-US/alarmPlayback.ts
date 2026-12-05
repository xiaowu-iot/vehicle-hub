/** Alarm-period playback: recorded video and track */
export default {
  videoButton: 'Play recording',
  trackButton: 'Track playback',
  videoTip:
    "Fetch the terminal's recordings for the alarm period — works even if attachments were never uploaded or got lost",
  trackTip: 'See how the vehicle moved before and after the alarm',
  title: 'Recordings during the alarm',
  margin: 'Margin',
  seconds: '{n} s',
  minutes: '{n} min',
  requery: 'Query again',
  loading: 'Querying recordings on the terminal…',
  pick: 'Click a segment on the right to play',
  noRecording:
    'No recordings on the terminal for this period (recording off, storage overwritten, or terminal offline)',
  stillRecording:
    'The alarm is very recent and the terminal may still be writing this recording. Try "Query again" in a few minutes',
  channel: 'Channel',
  segment: 'Segment',
  duration: 'Duration',
  size: 'Size',
  hint: 'Only the part inside the alarm period is played; the terminal must be online. The segment covering the alarm start plays automatically.',
  cellTitle: '{plate} · CH {channel} · {time}',
}
