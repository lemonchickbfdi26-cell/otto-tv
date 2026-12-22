// Мост между лицом Отто и Android: ИИ, голос, микрофон, действия.
// Подменяет claude.use(...) из прототипа, поэтому основной код лица почти не меняется.
(function () {
  var A = window.Android;
  window.__ANDROID__ = !!A;
  window.__lite = true; // маленькая модель на ноутбуке: короткие правила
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
    '\nKION — онлайн-кинотеатр МТС с фильмами и сериалами, приложение на тебе; YouTube — видео. ' +
    'Чтобы ты запомнил новый канал или передачу, сэр открывает его в KION и жмёт «Поделиться» → otto.' +
    '\nХарактер: ты вежливый, но гордый и обидчивый; на хамство можешь огрызнуться и разозлиться, а не терпеть. Отвечай по-русски, грамотно, 1–2 фразы.';

  function nrm(s) { return String(s || '').toLowerCase().replace(/ё/g, 'е').replace(/[.,!?«»"'’\-–—_:;()]/g, ' ').replace(/\s+/g, ' ').trim(); }
  // «как звучит»: латиница → кириллица, буквы по названиям («эс тэ эс» → «стс»)
  var LAT = {a:'а',b:'б',c:'с',d:'д',e:'е',f:'ф',g:'г',h:'х',i:'и',j:'дж',k:'к',l:'л',m:'м',n:'н',o:'о',p:'п',q:'к',r:'р',s:'с',t:'т',u:'у',v:'в',w:'в',x:'кс',y:'й',z:'з'};
  var NAMES = {'эс':'с','тэ':'т','те':'т','вэ':'в','ве':'в','ха':'х','эн':'н','эм':'м','бэ':'б','бе':'б','дэ':'д','де':'д','пэ':'п','пе':'п','эр':'р','эф':'ф','эл':'л','ка':'к','зэ':'з','же':'ж','гэ':'г','ге':'г'};
  function snd(x) {
    var w = nrm(x).replace(/[a-z]/g, function (c) { return LAT[c]; }).split(' ');
    var out = [], acc = '';
    for (var i = 0; i < w.length; i++) {
      if (NAMES[w[i]]) { acc += NAMES[w[i]]; continue; }
      if (acc) { out.push(acc); acc = ''; } out.push(w[i]);
    }
    if (acc) out.push(acc);
    return out.join(' ');
  }
  function dice(a, b) {
    a = a.replace(/ /g, ''); b = b.replace(/ /g, '');
    if (a === b) return 1; if (a.length < 2 || b.length < 2) return 0;
    var m = {}, n = 0, i;
    for (i = 0; i < a.length - 1; i++) { var g = a.substr(i, 2); m[g] = (m[g] || 0) + 1; }
    for (i = 0; i < b.length - 1; i++) { var h = b.substr(i, 2); if (m[h] > 0) { m[h]--; n++; } }
    return 2 * n / (a.length + b.length - 2);
  }
  window.__snd = snd; window.__dice = dice;
  function el(id) { return document.getElementById(id); }
  function chanLine() {
    if (window.__lite) return '\nКаналы KION включает программа сама. О написании названий не спорь.';
    try { var n = Object.keys(JSON.parse(A.channels())); return n.length ? '\nТы помнишь каналы и передачи: ' + n.join(', ') + '.' : ''; } catch (e) { return ''; }
  }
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
        if (/не отвечает|не настроен/.test(er)) window.__aiBusyUntil = Date.now() + 60000; // ноутбук выключен — сам не дёргается минуту
        showErr('Не могу думать: ' + er);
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
    _fg: function (v) {
      if (!v) O._leftAt = Date.now();
      else if (!fg && O._leftAt) {
        var min = Math.round((Date.now() - O._leftAt) / 60000);
        // сэр смотрел KION/YouTube — это нормально, не считаем это тишиной и не обижаемся
        try { lastAct = now; nextAt = 0; } catch (e) {}
        if (min >= 2) window.__away = min;
      }
      fg = v;
    },
    _event: function (t) { if (finalCb) finalCb({ text: t, ev: true }); },
    _overlay: function (on) {
      window.__ov = on; ovLast = Date.now();
      document.body.classList.toggle('ov', on);
      if (on) document.body.classList.remove('dbg');
      document.body.classList.remove('ovfade');
    },
    _summoned: function () { convUntil = Date.now() + 12000; ovLast = Date.now(); },
    _panel: function () {
      if (window.__ov) { A.hideOverlay(); return; }
 document.body.classList.toggle('dbg'); },
    // ---------- память: факты о зрителе, по одному в строке (R001/memory.txt) ----------
    facts: function () {
      try { return String(A.memory() || '').split(/\r?\n/).map(function (s) { return s.trim(); }).filter(Boolean); } catch (e) { return []; }
    },
    addFact: function (f) {
      f = String(f || '').replace(/\s+/g, ' ').trim().slice(0, 140);
      if (f.length < 3) return false;
      var a = O.facts(), n = nrm(f);
      if (a.some(function (x) { return dice(nrm(x), n) > 0.85; })) return false;
      a.push(f); if (a.length > 60) a.shift();
      A.saveMemory(a.join('\n')); return true;
    },
    // факт, который заметила сама модель: берём, только если он опирается на слова зрителя, а не выдуман
    noticed: function (f, said) {
      if (typeof f !== 'string' || f.length < 6 || f.length > 140 || O.facts().length >= 50) return;
      var stems = nrm(said).split(' ').filter(function (w) { return w.length >= 4; }).map(function (w) { return w.slice(0, 4); });
      var hit = nrm(f).split(' ').some(function (w) { return w.length >= 4 && !/^(зрит|хозя)/.test(w) && stems.indexOf(w.slice(0, 4)) >= 0; });
      if (hit) O.addFact(f);
    },
    factsLine: function () {
      var out = [], n = 0, a = O.facts();
      for (var i = a.length - 1; i >= 0 && n + a[i].length < 1200; i--) { out.unshift(a[i]); n += a[i].length; }
      return out.length ? 'Что ты помнишь о зрителе (часть записана его словами, «я» там — это он): ' + out.join('; ') + '.\n' : '';
    },
    // «запомни, что…», «забудь, что…», «забудь всё» — сразу, без ИИ
    memo: function (text) {
      var t = String(text).replace(WAKE, ' ').replace(/^[\s,.!:—-]+/, '').replace(/\s+/g, ' ').trim(), m;
      if (/^забудь вс[её]( обо мне| про меня)?[.!]?$/i.test(t)) { A.saveMemory(''); return 'wipe'; }
      if ((m = t.match(/^запомни[,:]?\s+(?:что\s+)?(.{3,})$/i))) { O.addFact(m[1]); return 'saved'; }
      if ((m = t.match(/^забудь[,:]?\s+(?:что\s+|про\s+|о том,? что\s+)?(.{3,})$/i))) {
        var a = O.facts(), q = nrm(m[1]), bi = -1, bs = 0.45;
        a.forEach(function (x, i) { var y = nrm(x), s = y.indexOf(q) >= 0 ? 1 : dice(y, q); if (s > bs) { bs = s; bi = i; } });
        if (bi < 0) return 'nofact';
        a.splice(bi, 1); A.saveMemory(a.join('\n')); return 'forgot';
      }
      return null;
    },
    // Понять простую команду без ИИ: «открой кион», «включи на ютубе котиков», «найди в интернете…», «домой»
    runPending: function () { var f = O._pend; O._pend = null; clearTimeout(O._pendT); if (f) f(); },
    later: function (f) { O._pend = f; clearTimeout(O._pendT); O._pendT = setTimeout(O.runPending, 15000); },
    intent: function (text) {
      var t = ' ' + nrm(text) + ' ';
      t = t.replace(WAKE, ' ').replace(/\s+/g, ' ');
      var m, r;
      if (window.__ov && / (уйди|уходи|спрячься|исчезни|свободен|скройся|не мешай|отстань|брысь|пока|прячься) /.test(t)) {
        O.later(function () { A.hideOverlay(); }); return 'спрятаться с экрана';
      }
      if (/(выключи|закрой|убери|хватит)\s+(кион|kion|ютуб|youtube|видео|фильм|кино)|\sдомой\s|вернись на (свой )?экран/.test(t)) {
        if (fg && !window.__ov) return null; // и так дома
        O.later(function () { A.action('home', ''); }); return 'вернуться на свой экран';
      }
      if ((m = t.match(/(?:включи|поставь|найди|покажи|открой)\s+(?:мне\s+)?(?:на|в)\s+(?:ютуб\S*|youtube)\s+(.+)/)) ||
          (m = t.match(/(?:ютуб\S*|youtube)\s+(?:включи|поставь|найди|покажи)?\s*(.+)/))) {
        var q = m[1].trim(); if (q.length > 1) { O.later(function () { A.action('youtube', q); }); return 'включить на YouTube «' + q + '»'; }
      }
      if ((m = t.match(/(?:найди|поищи|загугли)\s+(?:в\s+)?(?:интернете|сети|гугле|яндексе)\s+(.+)/))) {
        var w = m[1].trim(); O.later(function () { A.action('web', w); }); return 'открыть поиск «' + w + '»';
      }
      if (/(загрузи|обнови|скачай|найди)\s+(все\s+)?каналы/.test(t)) { O.later(function () { A.importKion(); }); return 'загрузить список каналов KION, ответ придёт отдельно'; }
      // запомненные каналы и передачи — только точное совпадение слова («включи СТС», «поставь Симпсонов»)
      try {
        var ch = JSON.parse(A.channels()), best = '', bestUrl = '';
        for (var raw in ch) {
          var name = nrm(raw); if (name.length < 3) continue;
          var hit = t.indexOf(' ' + name + ' ') >= 0;
          if (!hit && name.length >= 6 && name.indexOf(' ') < 0) hit = t.indexOf(' ' + name.slice(0, name.length - 2)) >= 0; // склонения: «симпсонов»
          if (hit && name.length > best.length) { best = name; bestUrl = ch[raw]; }
        }
        // не нашли точно — ищем похожее: голос пишет «ВХС кадетский» вместо «VHS-детский», «эс тэ эс» вместо «СТС»
        if (!best) {
          var mq = t.match(/(?:включи|поставь|покажи|открой|переключи(?:сь)?(?: на)?|хочу|давай)\s+(.+)/);
          if (mq) {
            var q = snd(mq[1].replace(/ (мне|канал|телеканал|пожалуйста|плиз|на|в|кион|kion|программу|передачу) /g, ' ').replace(/^(мне|канал|телеканал|на) /, '')).split(' ').filter(Boolean);
            var bs = 0;
            for (var r2 in ch) {
              var ck = snd(r2), cn = ck.split(' ').length, sc = 0;
              for (var w = Math.max(1, cn - 1); w <= cn + 1; w++)
                for (var i = 0; i + w <= q.length; i++) sc = Math.max(sc, dice(ck, q.slice(i, i + w).join(' ')));
              if (sc > bs) { bs = sc; best = r2; bestUrl = ch[r2]; }
            }
            if (bs < 0.62) best = '';
          }
        }
        if (best && /(включи|поставь|покажи|открой|хочу|давай|переключи)/.test(t)) { O.later(function () { A.action('url', bestUrl); }); return 'включить «' + best + '»'; }
      } catch (e) {}
      if ((m = t.match(/ (?:включи|поставь|переключи(?:сь)? на) (?:канал |телеканал )?(.+)/)) && !/(ютуб|youtube|музык|песн|свет|звук|громк|микрофон|кион|kion)/.test(t)) {
        var cq = m[1].trim();
        if (/^(канал|телеканал|тв|телевизор|кион)/.test(m[1]) || cq.split(' ').length <= 3) {
          O.later(function () { A.action('app', 'KION'); showErr('«' + cq + '» нет в моём списке каналов — открыл KION. В панели: «Загрузить каналы KION».'); });
          return 'открыть KION — канала «' + cq + '» нет в списке';
        }
      }
      if (/(кион|kion|кинотеатр|посмотреть (фильм|кино|сериал)|хочу (фильм|кино|сериал))/.test(t)) {
        O.later(function () { A.action('app', 'KION'); }); return 'открыть KION';
      }
      if ((m = t.match(/(?:открой|запусти)\s+(?:приложение\s+)?([a-zа-я0-9][a-zа-я0-9 \-]{1,25})/))) {
        var an = m[1].trim(); if (A.hasApp(an)) { O.later(function () { A.action('app', an); }); return 'открыть приложение «' + an + '»'; }
      }
      return null;
    },
    // ищем канал по звучанию среди загруженных из KION; null — не нашли
    findChannel: function (q) {
      try {
        var ch = JSON.parse(A.channels()), qq = snd(q).split(' ').filter(Boolean), best = null, bs = 0;
        for (var r in ch) {
          var ck = snd(r), cn = ck.split(' ').length, sc = 0;
          for (var w = Math.max(1, cn - 1); w <= cn + 1; w++)
            for (var i = 0; i + w <= qq.length; i++) sc = Math.max(sc, dice(ck, qq.slice(i, i + w).join(' ')));
          if (sc > bs) { bs = sc; best = r; }
        }
        return bs >= 0.62 ? { name: best, url: ch[best] } : null;
      } catch (e) { return null; }
    },
    action: function (a) {
      if (!a || typeof a !== 'object' || !a['do']) return;
      var d = String(a['do']), arg = String(a.arg || ''), u = nrm(window.__lastUser || '');
      // модель любит гуглить каналы: YouTube и поиск — только если сэр сам их назвал
      if (d === 'youtube' && !/(ютуб|youtube|ролик|видос|клип)/.test(u)) d = 'channel';
      if (d === 'web' && !/(найди|поищи|интернет|гугл|загугли|яндекс|узнай)/.test(u)) d = 'channel';
      if (d === 'app' || d === 'channel') {
        var c = O.findChannel(arg) || O.findChannel(u);
        if (c) { A.action('url', c.url); return; }
        if (d === 'channel') { A.action('app', 'KION'); showErr('Канала «' + arg + '» нет в списке — открыл KION. Нажми в панели «Загрузить каналы KION».'); return; }
      }
      var r = A.action(d, arg);
      if (r === 'notfound') showErr('Не нашёл приложение «' + arg + '».');
    }
  };

  // Высота голоса для режимов из прототипа
  var VOICE = { airy: [1.35, 1.0], glassy: [1.5, 1.2], buttery: [0.85, 0.95], rounded: [1.15, 1.0] };

  window.claude = {
    use: function (name) {
      if (name === 'sample') return Promise.resolve(function (prompt) {
        return new Promise(function (res, rej) {
          var id = 'a' + (++seq); pend[id] = { res: res, rej: rej };
          setTimeout(function () { if (pend[id]) { delete pend[id]; var e = new Error('timeout'); e.code = 'timeout'; rej(e); } }, 300000);
          var P = String(prompt), k = P.indexOf('<<<DYN>>>');
          // неизменная часть впереди (её ИИ на ноутбуке запоминает между запросами), меняющаяся — в конце
          var EXTRA = window.__lite ? '' : ACTIONS;
          if (k >= 0) P = P.slice(0, k) + EXTRA + '<<<DYN>>>' + P.slice(k + 9) + chanLine();
          else P = P + EXTRA + chanLine();
          A.ai(id, P);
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
    box.innerHTML = '<input id="localIn" autocomplete="off" placeholder="Свой ИИ: 192.168.1.5:11434 qwen2.5:7b">' +
      '<button id="localSave" type="button">Сохранить свой ИИ</button><button id="kionLoad" type="button">Загрузить каналы KION</button><button id="landT" type="button">Всё лёжа: вкл</button><button id="micT" type="button">Микрофон: вкл</button><button id="bgT" type="button">Слушать поверх видео: выкл</button>' +
      '<button id="pClose" type="button">Закрыть панель</button>';
    p.insertBefore(box, p.firstChild);
    var stat = document.createElement('p'); stat.className = 'note'; stat.id = 'stat'; p.appendChild(stat);
    var listenOn = true;
    function showStat() {
      try {
        var s = JSON.parse(A.status());
        listenOn = s.listen; landOn = s.landscape !== false; el('landT').textContent = 'Всё лёжа: ' + (landOn ? 'вкл' : 'выкл');
        el('micT').textContent = 'Микрофон: ' + (s.listen ? 'вкл' : 'выкл');
        bgOn = !!s.bgListen; el('bgT').textContent = 'Слушать поверх видео: ' + (bgOn ? 'вкл' : 'выкл');
        stat.textContent = 'Свой ИИ: ' + (s.local || 'не настроен — впиши в панели или в ' + s.localPath) +
          ' · сейчас думает: ' + (O.provider || '—') + ' · распознавание речи: ' + (s.mic ? 'есть' : 'нет') +
          ' · голос: ' + (s.tts ? (s.ttsRu ? 'русский' : 'нет русского голоса!') : 'загружается') + ' · Android ' + s.android;
        if (s.local && !el('localIn').value) el('localIn').placeholder = s.local;
      } catch (e) {}
    }
    var landOn = true, bgOn = false;
    el('bgT').onclick = function () { bgOn = !bgOn; A.bgListen(bgOn); el('bgT').textContent = 'Слушать поверх видео: ' + (bgOn ? 'вкл' : 'выкл'); };
    el('landT').onclick = function () { landOn = !landOn; A.landscape(landOn); el('landT').textContent = 'Всё лёжа: ' + (landOn ? 'вкл' : 'выкл'); };
    el('kionLoad').onclick = function () { A.importKion(); note('Загружаю каналы KION…'); };
    el('localSave').onclick = function () { A.setLocal(el('localIn').value.trim()); showStat(); note('Свой ИИ сохранён.'); };
    el('micT').onclick = function () { A.listen(!listenOn); setTimeout(showStat, 300); };
    el('pClose').onclick = O._panel;
    setInterval(function () { if (document.body.classList.contains('dbg')) showStat(); }, 1500);
    setTimeout(function () {
      showStat();
      try {
        var s = JSON.parse(A.status());
        if (!s.local) showErr('Мозг не подключён: нажми «Назад» и впиши адрес ноутбука с Ollama, например 192.168.1.5:11434 qwen2.5:7b');
        else if (s.tts && !s.ttsRu) showErr('Нет русского голоса: установи «Синтез речи Google» и выбери русский.');
        else if (!s.mic) showErr('Нет распознавания речи: нужно приложение Google.');
      } catch (e) {}
    }, 2500);
  });
})();
