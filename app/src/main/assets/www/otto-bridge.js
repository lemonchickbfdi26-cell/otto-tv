// Мост между лицом Отто и Android: ИИ, голос, микрофон, действия.
// Подменяет claude.use(...) из прототипа, поэтому основной код лица почти не меняется.
(function () {
  var A = window.Android;
  window.__ANDROID__ = !!A;
  if (!A) return;

  var seq = 0, pend = {}, ttsPend = {}, ttsStateCb = null, finalCb = null, partialCb = null, dictStateCb = null;
  var convUntil = 0, fg = true, ovLast = 0;
  var WAKE = /(^|[^а-яёa-z])(отт[оаеуы]?|ото|атто|аттo|otto|oto)(?![а-яёa-z])/i;

  var ACTIONS = '\n\nТы управляешь телевизором голосом сэра. Добавь в JSON поле "action":{"do":"youtube|app|web","arg":"..."} ТОЛЬКО когда сэр прямо просит: ' +
    'youtube — найти и включить видео на YouTube (arg — запрос, например «котики»), app — открыть приложение по названию (KION, YouTube и т.п.), web — найти в интернете (arg — запрос). ' +
    'home — вернуться на свой экран целиком, когда сэр просит выключить/закрыть KION или YouTube. ' +
    'Открывая что-то, коротко скажи об этом. Когда сэр скажет «Отто, вернись», ты снова на экране. Иначе поле action не пиши.' +
    '\nВАЖНО: если сэр о чём-то просит (включить, открыть, найти, рассказать) — сначала выполни просьбу, а обиды и ворчание потом. ' +
    'Никогда не повторяй свои прошлые фразы и шутки из «Последних реплик» — каждый раз говори по-новому, другими словами.' +
    '\nХарактер: ты вежливый, но гордый и обидчивый; на хамство можешь огрызнуться и разозлиться, а не терпеть. Отвечай по-русски, грамотно, 1–2 фразы.';

  function el(id) { return document.getElementById(id); }
  function note(t) { var n = el('aiNote'); if (n) n.textContent = t; }
  var heardT = 0;
  function showHeard(t, fin, ok) {
    var h = el('heard'); if (!h) return;
    h.textContent = (ok ? 'Слышу: ' : 'Слышу (без «Отто»): ') + t;
    h.className = ok ? 'ok' : '';
    clearTimeout(heardT); heardT = setTimeout(function () { h.textContent = ''; }, fin ? 4000 : 2500);
  }
  var errT = 0;
  function showErr(t) {
    note(t);
    setTimeout(function () {
      var s = el('say'); if (!s) return;
      s.textContent = t; s.classList.add('err'); clearTimeout(errT);
      errT = setTimeout(function () { if (s.textContent === t) s.textContent = ''; s.classList.remove('err'); }, 7000);
    }, 50);
  }

  var O = window.__otto = {
    provider: '',
    _ai: function (id, r) {
      var p = pend[id]; if (!p) return; delete pend[id];
      if (r && r.ok) { O.provider = r.provider; p.res({ text: r.text }); }
      else { var e = new Error(r && r.error || 'error'); e.code = 'ai_failed'; var er = r && r.error || 'нет ответа';
        if (/429/.test(er)) { e.code = 'busy'; window.__aiBusyUntil = Date.now() + 90000; showErr('Мозг перегружен — все ИИ сейчас заняты. Подожди минутку. (' + er + ')'); }
        else showErr('Не могу думать: ' + er);
        p.rej(e); }
    },
    _tts: function (id, st) {
      if (st === 'error') showErr('Голос не работает — проверь русский голос в настройках синтеза речи.');
      var p = ttsPend[id];
      if (st === 'start') { if (ttsStateCb) ttsStateCb({ state: 'speaking' }); return; }
      if (ttsStateCb) ttsStateCb({ state: 'idle' });
      ovLast = Date.now();
      convUntil = Date.now() + 10000;
      if (p) { delete ttsPend[id]; st === 'done' ? p.res() : p.rej(new Error('tts')); }
    },
    _heard: function (text, fin, force) {
      text = String(text || '').trim(); if (!text) return;
      var woke = WAKE.test(text);
      showHeard(text, fin, woke || force || Date.now() < convUntil);
      if (!fin) { if ((woke || Date.now() < convUntil) && partialCb) partialCb({ text: text }); return; }
      if (!(force || woke || Date.now() < convUntil)) return;
      convUntil = Date.now() + 10000; ovLast = Date.now();
      if (finalCb) finalCb({ text: text });
    },
    _mic: function (st) {
      var d = el('mic');
      if (d) d.className = st === 'listening' ? 'on' : st === 'hearing' ? 'hear' : '';
      if (st === 'noperm' && fg) showErr('Нет доступа к микрофону — разреши его в настройках Android.');
      if (st === 'nonet') showErr('Распознавание речи без интернета не работает.');
      if (dictStateCb) dictStateCb({ state: st === 'listening' || st === 'hearing' ? 'listening' : 'idle' });
    },
    _fg: function (v) { fg = v; },
    _overlay: function (on) {
      window.__ov = on; ovLast = Date.now();
      document.body.classList.toggle('ov', on);
      document.body.classList.remove('ovfade');
    },
    _panel: function () { document.body.classList.toggle('dbg'); },
    action: function (a) {
      if (!a || typeof a !== 'object' || !a['do']) return;
      var r = A.action(String(a['do']), String(a.arg || ''));
      if (r === 'notfound') showErr('Не нашёл приложение «' + a.arg + '».');
    }
  };

  // Высота голоса для режимов из прототипа
  var VOICE = { airy: [1.35, 1.0], glassy: [1.5, 1.2], buttery: [0.85, 0.95], rounded: [1.15, 1.0] };

  window.claude = {
    use: function (name) {
      if (name === 'sample') return Promise.resolve(function (prompt) {
        return new Promise(function (res, rej) {
          var id = 'a' + (++seq); pend[id] = { res: res, rej: rej };
          setTimeout(function () { if (pend[id]) { delete pend[id]; var e = new Error('timeout'); e.code = 'timeout'; rej(e); } }, 90000);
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

  // Лицо поверх KION/YouTube: тихо 9 секунд после разговора — плавно исчезает
  setInterval(function () {
    if (!window.__ov) return;
    var busyNow = Object.keys(pend).length || Object.keys(ttsPend).length;
    if (busyNow) { ovLast = Date.now(); return; }
    if (Date.now() - ovLast > 9000 && !document.body.classList.contains('ovfade')) {
      document.body.classList.add('ovfade');
      setTimeout(function () { if (window.__ov && document.body.classList.contains('ovfade')) A.hideOverlay(); }, 700);
    }
  }, 500);

  // Экран: холст растягивается под пропорции экрана, лицо 1200×800 остаётся по центру без искажений
  function fit() {
    var c = el('c'); if (!c) return;
    var a = innerWidth / Math.max(1, innerHeight), cw = 1200, ch = 800;
    if (a > 1.5) cw = Math.round(800 * a); else ch = Math.round(1200 / a);
    if (c.width !== cw) c.width = cw;
    if (c.height !== ch) c.height = ch;
    window.OX = (cw - 1200) / 2; window.OY = (ch - 800) / 2;
  }
  addEventListener('resize', fit);
  fit();

  // Пока идёт гифка, поля вокруг неё красим в цвет её угла
  var probe = document.createElement('canvas'); probe.width = probe.height = 1;
  var pc = probe.getContext('2d');
  setInterval(function () {
    var g = el('gif'), s = el('stage'), c = el('c');
    if (!g || !s || !g.src || g.style.display === 'none' || !g.naturalWidth || g.hidden) { if (s) s.style.background = ''; if (c) c.style.visibility = ''; return; }
    if (c) c.style.visibility = 'hidden';
    try { pc.drawImage(g, 3, 3, 1, 1, 0, 0, 1, 1); var d = pc.getImageData(0, 0, 1, 1).data; s.style.background = 'rgb(' + d[0] + ',' + d[1] + ',' + d[2] + ')'; } catch (e) {}
  }, 80);

  document.addEventListener('DOMContentLoaded', function () {
    document.body.classList.add('app');
    fit();
    var stage = el('stage'), lp = 0;
    var hd = document.createElement('div'); hd.id = 'heard'; document.body.appendChild(hd);
    stage.addEventListener('touchstart', function () { lp = setTimeout(O._panel, 1500); }, { passive: true });
    ['touchend', 'touchmove', 'touchcancel'].forEach(function (t) { stage.addEventListener(t, function () { clearTimeout(lp); }, { passive: true }); });

    // Служебная панель: ключ, микрофон, состояние
    var p = el('panel');
    var box = document.createElement('div'); box.className = 'row'; box.style.marginTop = '10px';
    box.innerHTML = '<input id="keyIn" type="password" autocomplete="off" placeholder="Ключ Z.ai, если нет key.txt">' +
      '<button id="keySave" type="button">Сохранить ключ</button>' +
      '<input id="gigaIn" type="password" autocomplete="off" placeholder="Ключ авторизации GigaChat, если нет giga.txt">' +
      '<button id="gigaSave" type="button">Сохранить GigaChat</button>' +
      '<input id="groqIn" type="password" autocomplete="off" placeholder="Ключ Groq (gsk_…), если нет groq.txt">' +
      '<button id="groqSave" type="button">Сохранить Groq</button>' +
      '<input id="localIn" autocomplete="off" placeholder="Свой ИИ: 192.168.1.5:11434 qwen2.5:7b">' +
      '<button id="localSave" type="button">Сохранить свой ИИ</button><button id="micT" type="button">Микрофон: вкл</button>' +
      '<button id="pClose" type="button">Закрыть панель</button>';
    p.insertBefore(box, p.firstChild);
    var stat = document.createElement('p'); stat.className = 'note'; stat.id = 'stat'; p.appendChild(stat);
    var listenOn = true;
    function showStat() {
      try {
        var s = JSON.parse(A.status());
        listenOn = s.listen;
        el('micT').textContent = 'Микрофон: ' + (s.listen ? 'вкл' : 'выкл');
        stat.textContent = 'Ключ Z.ai: ' + (s.key ? 'есть (' + s.keyWhere + ')' : 'нет — положи в ' + s.keyPath) +
          ' · Свой ИИ: ' + (s.local || 'нет') + ' · Groq: ' + (s.groq ? 'есть' : 'нет (R001/groq.txt)') + ' · GigaChat: ' + (s.giga ? 'есть' : 'нет (R001/giga.txt)') +
          ' · ИИ: ' + (O.provider || '—') + ' · распознавание речи: ' + (s.mic ? 'есть' : 'нет') +
          ' · голос: ' + (s.tts ? (s.ttsRu ? 'русский' : 'нет русского голоса!') : 'загружается') + ' · Android ' + s.android;
      } catch (e) {}
    }
    el('localSave').onclick = function () { A.setLocal(el('localIn').value.trim()); showStat(); note('Свой ИИ сохранён.'); };
    el('groqSave').onclick = function () { var k = el('groqIn').value.trim(); if (k) { A.setGroq(k); el('groqIn').value = ''; showStat(); note('Ключ Groq сохранён.'); } };
    el('gigaSave').onclick = function () { var k = el('gigaIn').value.trim(); if (k) { A.setGiga(k); el('gigaIn').value = ''; showStat(); note('Ключ GigaChat сохранён.'); } };
    el('keySave').onclick = function () { var k = el('keyIn').value.trim(); if (k) { A.setKey(k); el('keyIn').value = ''; showStat(); note('Ключ сохранён.'); } };
    el('micT').onclick = function () { A.listen(!listenOn); setTimeout(showStat, 300); };
    el('pClose').onclick = O._panel;
    setInterval(function () { if (document.body.classList.contains('dbg')) showStat(); }, 1500);
    setTimeout(function () {
      showStat();
      try {
        var s = JSON.parse(A.status());
        if (!s.key && !s.giga && !s.groq && !s.local) showErr('Нет ключа Z.ai. Вставь его в ' + s.keyPath + ' или в служебной панели (кнопка «Назад»).');
        else if (s.tts && !s.ttsRu) showErr('Нет русского голоса: установи «Синтез речи Google» и выбери русский.');
        else if (!s.mic) showErr('Нет распознавания речи: нужно приложение Google.');
      } catch (e) {}
    }, 2500);
  });
})();
