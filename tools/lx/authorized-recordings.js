/**
 * @name OhMyMusic LX authorized recordings QA
 * @description Full recordings by Kevin MacLeod (incompetech.com), CC BY 3.0. QA only.
 * @author OhMyMusic QA
 * @version 1.0.0
 */
const { on, send, EVENT_NAMES } = globalThis.lx;
const recordings = {
  monkeysspinningmonkeys: {
    seconds: 125,
    file: 'e/e9/Monkeys_Spinning_Monkeys_%28ISRC_USUAN1400011%29.mp3',
  },
  sneakysnitch: {
    seconds: 137,
    file: '1/1f/Sneaky_Snitch_%28ISRC_USUAN1100772%29.mp3',
  },
  fluffingaduck: {
    seconds: 67,
    file: '2/27/Fluffing_a_Duck_%28ISRC_USUAN1100768%29.mp3',
    target: 'tx',
  },
};
const capabilities = {
  name: 'OhMyMusic LX authorized recordings QA',
  type: 'music',
  actions: ['musicUrl'],
  qualitys: ['128k'],
};

function titleKey(value) {
  return String(value).toLowerCase().replace(/[^a-z]/g, '');
}

on(EVENT_NAMES.request, async ({ source, action, info }) => {
  if (action !== 'musicUrl' || !['wy', 'tx'].includes(source)) throw new Error('QA_ACTION');
  const music = info.musicInfo;
  if (!music || !music.songmid || titleKey(music.singer) !== 'kevinmacleod') {
    throw new Error('QA_RECORDING');
  }
  const recording = recordings[titleKey(music.name)];
  const interval = /^(\d+):(\d{2})$/.exec(music.interval);
  if (!recording || !interval || Math.abs(Number(interval[1]) * 60 + Number(interval[2]) - recording.seconds) > 2) {
    throw new Error('QA_RECORDING');
  }
  if (recording.target && recording.target !== source) throw new Error('QA_TRY_QQ');
  if (info.type !== '128k') throw new Error('QA_QUALITY');
  return 'https://upload.wikimedia.org/wikipedia/commons/' + recording.file + '?lxqa=' + Date.now();
});

send(EVENT_NAMES.inited, {
  status: true,
  openDevTools: false,
  sources: { wy: capabilities, tx: capabilities },
});
