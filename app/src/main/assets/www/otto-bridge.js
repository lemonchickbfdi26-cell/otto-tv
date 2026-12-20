// Мост между лицом Отто и Android: ИИ, голос, микрофон, действия.
// Подменяет claude.use(...) из прототипа, поэтому основной код лица почти не меняется.
(function () {
  var A = window.Android;
  window.__ANDROID__ = !!A;
  if (!A) return;

  var seq = 0, pend = {}, ttsPend = {}, ttsStateCb = null, finalCb = null, partialCb = null, dictStateCb = null;
  var convUntil = 0, fg = true;
  var WAKE = /(^|[^а-яёa-z])(отто|ото|отта|атто|otto)(?![а-яёa-z])/i;

  var ACTIONS = '\n\nТы управляешь телевизором голосом сэра. Добавь в JSON поле "action":{"do":"youtube|app|web","arg":"..."} ТОЛЬКО когда сэр прямо просит: ' +
    'youtube — найти и включить видео на YouTube (arg — запрос, например «котики»), app — открыть приложение по названию (KION, YouTube и т.п.), web — найти в интернете (arg — запрос). ' +
    'Открывая что-то, коротко скажи об этом. Когда сэр скажет «Отто, вернись», ты снова на экране. Иначе поле action не пиши.' +
    '\nХарактер: ты вежливый, но гордый и обидчивый; на хамство можешь огрызнуться и разозлиться, а не терпеть. Отвечай по-русски, грамотно, 1–2 фразы.';

  function el(id) { return document.getElementById(id); }
  function note(t) { var n = el('aiNote'); if (n) n.textContent = t; }

  var O = window.__otto = {
    provider: '',
    _ai: function (id, r) {
      var p = pend[id]; if (!p) return; delete pend[id];
      if (r && r.ok) { O.provider = r.provider; p.res({ text: r.text }); }
      else { var e = new Error(r && r.error || 'error'); e.code = 'ai_failed'; note('ИИ не ответил: ' + (r && r.error || '')); p.rej(e); }
    },
    _tts: function (id, st) {
      var p = ttsPend[id];
      if (st === 'start') { if (ttsStateCb) ttsStateCb({ state: 'speaking' }); return; }
      if (ttsStateCb) ttsStateCb({ state: 'idle' });
      convUntil = Date.now() + 10000;
      if (p) { delete ttsPend[id]; st === 'done' ? p.res() : p.rej(new Error('tts')); }
    },
    _heard: function (text, fin, force) {
      text = String(text || '').trim(); if (!text) return;
      var woke = WAKE.test(text);
      if (!fin) { if ((woke || Date.now() < convUntil) && partialCb) partialCb({ text: text }); return; }
      if (!(force || woke || Date.now() < convUntil)) return;
      convUntil = Date.now() + 10000;
      if (finalCb) finalCb({ text: text });
    },
    _mic: function (st) {
      var d = el('mic');
      if (d) d.className = st === 'listening' ? 'on' : st === 'hearing' ? 'hear' : '';
      if (st === 'noperm') note('Нет доступа к микрофону — разреши его в настройках Android.');
      if (st === 'nonet') note('Распознавание речи без интернета не работает.');
      if (dictStateCb) dictStateCb({ state: st === 'listening' || st === 'hearing' ? 'listening' : 'idle' });
    },
    _fg: function (v) { fg = v; },
    _panel: function () { document.body.classList.toggle('dbg'); },
    action: function (a) {
      if (!a || typeof a !== 'object' || !a['do']) return;
      var r = A.action(String(a['do']), String(a.arg || ''));
      if (r === 'notfound') note('Не нашёл приложение «' + a.arg + '».');
    }
  };

  // Высота голоса для режимов из прототипа
  var VOICE = { airy: [1.35, 1.0], glassy: [1.5, 1.2], buttery: [0.85, 0.95], rounded: [1.15, 1.0] };

  window.claude = {
    use: function (name) {
      if (name === 'sample') return Promise.resolve(function (prompt) {
        return new Promise(function (res, rej) {
          var id = 'a' + (++seq); pend[id] = { res: res, rej: rej };
          setTimeout(function () { if (pend[id]) { delete pend[id]; var e = new Error('timeout'); e.code = 'timeout'; rej(e); } }, 70000);
          A.ai(id, String(prompt) + ACTIONS);
        });
      });
      if (name === 'tts') return Promise.resolve({
        speak: function (text, opts) {
          var v = VOICE[opts && opts.voice] || [1.7, 1.1];
          return new Promise(function (res, rej) {
            var id = 't' + (++seq); ttsPend[id] = { res: res, rej: rej };
            if (!A.speak(id, String(text), v[0], v[1])) { delete ttsPend[id]; rej(new Error('tts')); }
          });
        },
        stop: function () { A.stopSpeak(); },
        onState: function (cb) { ttsStateCb = cb; }
      });
      if (name === 'dictation') return Promise.resolve({
        start: function () { A.listen(true); return Promise.resolve(); },
        stop: function () { A.listen(false); },
        onPartial: function (cb) { partialCb = cb; },
        onFinal: function (cb) { finalCb = cb; },
        onState: function (cb) { dictStateCb = cb; }
      });
      return Promise.resolve(null);
    }
  };

  // Экран: лицо 3:2 по центру, панель — только по кнопке «назад» или долгому нажатию
  function fit() {
    var s = el('stage'); if (!s) return;
    var W = innerWidth, H = innerHeight, w = W, h = W * 2 / 3;
    if (h > H) { h = H; w = H * 1.5; }
    s.style.width = w + 'px'; s.style.height = h + 'px';
  }
  addEventListener('resize', fit);

  document.addEventListener('DOMContentLoaded', function () {
    document.body.classList.add('app');
    fit();
    var stage = el('stage'), lp = 0;
    var mic = document.createElement('div'); mic.id = 'mic'; stage.appendChild(mic);
    stage.addEventListener('touchstart', function () { lp = setTimeout(O._panel, 1500); }, { passive: true });
    ['touchend', 'touchmove', 'touchcancel'].forEach(function (t) { stage.addEventListener(t, function () { clearTimeout(lp); }, { passive: true }); });

    // Служебная панель: ключ, микрофон, состояние
    var p = el('panel');
    var box = document.createElement('div'); box.className = 'row'; box.style.marginTop = '10px';
    box.innerHTML = '<input id="keyIn" type="password" autocomplete="off" placeholder="Ключ Z.ai, если нет key.txt">' +
      '<button id="keySave" type="button">Сохранить ключ</button><button id="micT" type="button">Микрофон: вкл</button>' +
      '<button id="pClose" type="button">Закрыть панель</button>';
    p.insertBefore(box, p.firstChild);
    var stat = document.createElement('p'); stat.className = 'note'; stat.id = 'stat'; p.appendChild(stat);
    var listenOn = true;
    function showStat() {
      try {
        var s = JSON.parse(A.status());
        listenOn = s.listen;
        el('micT').textContent = 'Микрофон: ' + (s.listen ? 'вкл' : 'выкл');
        stat.textContent = 'Ключ: ' + (s.key ? 'есть (' + s.keyWhere + ')' : 'нет — положи в ' + s.keyPath) +
          ' · ИИ: ' + (O.provider || '—') + ' · распознавание речи: ' + (s.mic ? 'есть' : 'нет') +
          ' · голос: ' + (s.tts ? (s.ttsRu ? 'русский' : 'нет русского голоса!') : 'загружается') + ' · Android ' + s.android;
      } catch (e) {}
    }
    el('keySave').onclick = function () { var k = el('keyIn').value.trim(); if (k) { A.setKey(k); el('keyIn').value = ''; showStat(); note('Ключ сохранён.'); } };
    el('micT').onclick = function () { A.listen(!listenOn); setTimeout(showStat, 300); };
    el('pClose').onclick = O._panel;
    setInterval(function () { if (document.body.classList.contains('dbg')) showStat(); }, 1500);
    setTimeout(function () {
      showStat();
      try { var s = JSON.parse(A.status()); if (!s.key) note('Нет ключа Z.ai — пока думаю через запасной ИИ. Ключ: ' + s.keyPath); } catch (e) {}
    }, 2500);
  });
})();
