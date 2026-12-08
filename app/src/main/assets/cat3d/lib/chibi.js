/*
 * YFChibi: karakter chibi 3D buatan Your Friends (tanpa file model).
 *   - nala   : gadis chibi rambut cepol, hoodie mint, tas ransel ungu
 *   - nabila : chibi berhijab & kacamata bulat, 5 model baju, tas ransel
 * build(kind) -> { group, height, outfits, setOutfit(i), update(t, dt, act, actT, fx) }
 * Aksi: idle, wave, walk, run, jump, back, love, dance, selfie, clap, shy, sleep, hug, thumb, pout
 */
(function (global) {
  'use strict';
  var T = global.THREE;

  function M(c, r, m) { return new T.MeshStandardMaterial({ color: c, roughness: r == null ? 0.55 : r, metalness: m || 0 }); }

  function canvasTex(draw, w, h) {
    var c = document.createElement('canvas'); c.width = w || 128; c.height = h || 128;
    draw(c.getContext('2d'), c.width, c.height);
    var t = new T.CanvasTexture(c); t.wrapS = t.wrapT = T.RepeatWrapping; return t;
  }
  function textSprite(txt, color, size) {
    var tex = canvasTex(function (g, w, h) {
      g.font = 'bold ' + (size || 46) + 'px sans-serif'; g.textAlign = 'center'; g.textBaseline = 'middle';
      g.fillStyle = color; g.fillText(txt, w / 2, h / 2 + 2);
    }, 64, 64);
    return new T.Sprite(new T.SpriteMaterial({ map: tex, transparent: true, depthWrite: false }));
  }
  function heartSprite() {
    var tex = canvasTex(function (g) {
      g.scale(2, 2); g.fillStyle = '#ff4f9a'; g.beginPath(); g.moveTo(32, 54);
      g.bezierCurveTo(4, 34, 8, 10, 24, 12); g.bezierCurveTo(30, 13, 32, 18, 32, 22);
      g.bezierCurveTo(32, 18, 34, 13, 40, 12); g.bezierCurveTo(56, 10, 60, 34, 32, 54); g.fill();
    });
    return new T.Sprite(new T.SpriteMaterial({ map: tex, transparent: true, depthWrite: false }));
  }

  // Motif kain untuk model baju
  var PAT = {
    batik: function () {
      return canvasTex(function (g, w, h) {
        g.fillStyle = '#8B5A2B'; g.fillRect(0, 0, w, h);
        g.strokeStyle = '#F2C879'; g.lineWidth = 4;
        for (var y = 16; y < h; y += 32) for (var x = 16; x < w; x += 32) {
          g.beginPath(); g.arc(x, y, 9, 0, 6.3); g.stroke();
          g.beginPath(); g.arc(x, y, 3, 0, 6.3); g.fillStyle = '#3B2414'; g.fill();
        }
        g.strokeStyle = '#3B2414'; g.lineWidth = 2;
        for (var k = 0; k < h; k += 32) { g.beginPath(); g.moveTo(0, k); g.bezierCurveTo(w / 3, k + 12, 2 * w / 3, k - 12, w, k); g.stroke(); }
      });
    },
    knit: function (base, line) {
      return canvasTex(function (g, w, h) {
        g.fillStyle = base; g.fillRect(0, 0, w, h); g.strokeStyle = line; g.lineWidth = 3;
        for (var x = 4; x < w; x += 10) { g.beginPath(); for (var y = 0; y <= h; y += 8) g.lineTo(x + ((y / 8) % 2 ? 3 : -3), y); g.stroke(); }
      });
    },
    flower: function (base) {
      return canvasTex(function (g, w, h) {
        g.fillStyle = base; g.fillRect(0, 0, w, h);
        var cols = ['#F29BB0', '#9EC7F0', '#F5C77E', '#B9A3FF'];
        for (var i = 0; i < 26; i++) {
          var x = (i * 37) % w, y = (i * 53) % h; g.fillStyle = cols[i % 4];
          for (var p = 0; p < 5; p++) { var a = p / 5 * 6.28; g.beginPath(); g.arc(x + Math.cos(a) * 4, y + Math.sin(a) * 4, 3, 0, 6.3); g.fill(); }
        }
      });
    },
    quilt: function () {
      return canvasTex(function (g, w, h) {
        g.fillStyle = '#F6CBD3'; g.fillRect(0, 0, w, h); g.strokeStyle = '#E3A9B5'; g.lineWidth = 3;
        for (var k = -h; k < w + h; k += 22) { g.beginPath(); g.moveTo(k, 0); g.lineTo(k + h, h); g.stroke(); g.beginPath(); g.moveTo(k, h); g.lineTo(k + h, 0); g.stroke(); }
      });
    },
    pleat: function (base, line) {
      return canvasTex(function (g, w, h) {
        g.fillStyle = base; g.fillRect(0, 0, w, h); g.fillStyle = line;
        for (var x = 0; x < w; x += 16) g.fillRect(x, 0, 3, h);
      });
    }
  };

  function build(kind) {
    var nabila = kind === 'nabila';
    var maruko = kind === 'maruko';
    var root = new T.Group();
    var body = new T.Group(); root.add(body);
    function mesh(g, m, x, y, z, p) { var o = new T.Mesh(g, m); o.position.set(x || 0, y || 0, z || 0); o.castShadow = true; (p || body).add(o); return o; }

    var skin = M(nabila ? 0xF6CDB4 : 0xFFD5BE, 0.6); skin.emissive = new T.Color(0x2a1a12);
    var eyeM = M(0x1E1418, 0.2), white = new T.MeshBasicMaterial({ color: 0xffffff });
    var blushM = new T.MeshBasicMaterial({ color: 0xFF8FB0, transparent: true, opacity: 0.5 });
    var lipM = M(nabila ? 0xD9466F : 0xC2446E, 0.35);
    var top = M(maruko ? 0xD9363E : nabila ? 0xA9ADB5 : 0x7EDBC4, 0.8), topDark = M(maruko ? 0xA9212A : nabila ? 0x8C9098 : 0x5FBFA8, 0.8);
    var pants = M(maruko ? 0xF2C94C : 0x2E3448, 0.8), sock = M(0xffffff, 0.8), shoe = M(0xFFF3F8, 0.4), sole = M(0xFF6FB5, 0.5);
    var bag = M(0xA98BFF, 0.5), bagDark = M(0x8A6BE8, 0.5), pink = M(0xFF5FA8, 0.4);
    if (maruko) { shoe.color.setHex(0xC92735); sole.color.setHex(0x8F1722); }

    // ---------- kaki ----------
    var legs = {}, legSkin = [];
    [-1, 1].forEach(function (s) {
      var g = new T.Group(); g.position.set(0.13 * s, 0.5, 0); body.add(g); legs[s] = g;
      legSkin.push(mesh(new T.CylinderGeometry(0.075, 0.065, 0.36, 14), nabila ? pants : skin, 0, -0.16, 0, g));
      mesh(new T.CylinderGeometry(0.078, 0.078, 0.14, 14), nabila ? pants : sock, 0, -0.33, 0, g);
      var sh = mesh(new T.SphereGeometry(0.11, 16, 12), shoe, 0, -0.43, 0.04, g); sh.scale.set(1, 0.62, 1.45);
      var so = mesh(new T.CylinderGeometry(0.1, 0.1, 0.03, 16), sole, 0, -0.48, 0.05, g); so.scale.set(1, 1, 1.5);
    });

    // ---------- badan & baju ----------
    var torso = new T.Group(); torso.position.y = 0.5; body.add(torso);
    var torsoMesh = mesh(new T.CylinderGeometry(0.27, 0.36, 0.56, 24), top, 0, 0.3, 0, torso);
    var hem = mesh(new T.TorusGeometry(0.355, 0.035, 10, 28), topDark, 0, 0.03, 0, torso); hem.rotation.x = Math.PI / 2;
    // rok / gamis panjang (dipakai beberapa model baju Nabila)
    var skirt = mesh(new T.CylinderGeometry(0.34, 0.46, 0.5, 28, 1, true), top, 0, -0.2, 0, torso); skirt.material = top; skirt.visible = false;
    var zipper = mesh(new T.BoxGeometry(0.018, 0.5, 0.02), M(0x222222, 0.4, 0.3), 0, 0.28, 0.315, torso); zipper.rotation.x = -0.16;
    var inner = mesh(new T.BoxGeometry(0.12, 0.5, 0.02), M(0xFFFFFF, 0.7), 0, 0.28, 0.312, torso); inner.rotation.x = -0.16; inner.visible = false;
    var collar = mesh(new T.TorusGeometry(0.26, 0.04, 8, 24), topDark, 0, 0.56, 0, torso); collar.rotation.x = Math.PI / 2; collar.visible = false;
    var hoodBack = mesh(new T.SphereGeometry(0.2, 16, 12), topDark, 0, 0.6, -0.2, torso); hoodBack.scale.set(1.4, 0.7, 0.7);
    if (!nabila && !maruko) [-1, 1].forEach(function (s) { var e = mesh(new T.ConeGeometry(0.06, 0.12, 10), topDark, 0.15 * s, 0.72, -0.24, torso); e.rotation.z = -0.4 * s; });

    // ---------- lengan ----------
    var arms = {};
    [-1, 1].forEach(function (s) {
      var g = new T.Group(); g.position.set(0.3 * s, 0.52, 0); torso.add(g); arms[s] = g;
      mesh(new T.CylinderGeometry(0.075, 0.09, 0.36, 14), top, 0, -0.17, 0, g);
      var cuff = mesh(new T.TorusGeometry(0.085, 0.022, 8, 18), topDark, 0, -0.35, 0, g); cuff.rotation.x = Math.PI / 2;
      mesh(new T.SphereGeometry(0.075, 14, 12), skin, 0, -0.41, 0, g);
    });
    var thumb = mesh(new T.CylinderGeometry(0.024, 0.024, 0.1, 8), skin, 0, -0.41, 0.07, arms[1]); thumb.rotation.x = Math.PI / 2; thumb.visible = false;
    var phone = new T.Group(); phone.position.set(0, -0.47, 0.05); arms[1].add(phone); phone.visible = false;
    mesh(new T.BoxGeometry(0.11, 0.2, 0.018), M(0x1b1b24, 0.3, 0.3), 0, 0, 0, phone);
    mesh(new T.BoxGeometry(0.1, 0.18, 0.004), new T.MeshBasicMaterial({ color: 0x7fd6ff }), 0, 0, -0.011, phone);
    var flash = new T.Mesh(new T.SphereGeometry(0.03, 8, 6), new T.MeshBasicMaterial({ color: 0xffffff, transparent: true, opacity: 0 }));
    flash.position.set(0.03, 0.07, 0.012); phone.add(flash);

    // bunga mawar merah besar (dipegang tangan kanan)
    var rose = new T.Group(); rose.position.set(0, -0.42, 0.04); arms[1].add(rose); rose.visible = false;
    var stem = mesh(new T.CylinderGeometry(0.014, 0.014, 0.55, 6), M(0x3E8E2F, 0.9), 0, 0.2, 0, rose); stem.rotation.x = 0;
    var bloom = new T.Group(); bloom.position.set(0, 0.5, 0); rose.add(bloom);
    var redM = M(0xD7182A, 0.85);
    for (var ri2 = 0; ri2 < 9; ri2++) { var pa = ri2 / 9 * Math.PI * 2, pr = ri2 < 3 ? 0.03 : 0.08; var pet = mesh(new T.SphereGeometry(0.07, 12, 10), redM, Math.cos(pa) * pr, ri2 < 3 ? 0.04 : 0, Math.sin(pa) * pr, bloom); pet.scale.set(1, 0.7, 1); }
    mesh(new T.SphereGeometry(0.06, 12, 10), M(0xA80F1E, 0.85), 0, 0.06, 0, bloom);
    [-1, 1].forEach(function (s) { var lf = mesh(new T.SphereGeometry(0.05, 8, 6), M(0x4CA83A, 0.9), 0.05 * s, 0.25, 0, rose); lf.scale.set(1.4, 0.4, 0.6); lf.rotation.z = 0.5 * s; });
    var ribbon = mesh(new T.TorusGeometry(0.03, 0.012, 6, 12), M(0xF5F5FF, 0.3), 0, 0.05, 0, rose); ribbon.rotation.x = Math.PI / 2;

    // ---------- tas ransel ----------
    var pack = new T.Group(); pack.position.set(0, 0.33, -0.38); torso.add(pack);
    mesh(new T.BoxGeometry(0.44, 0.48, 0.2), bag, 0, 0, 0, pack);
    var pt = mesh(new T.CylinderGeometry(0.1, 0.1, 0.44, 20, 1, false, 0, Math.PI), bag, 0, 0.24, 0, pack); pt.rotation.z = Math.PI / 2; pt.rotation.y = Math.PI / 2;
    mesh(new T.BoxGeometry(0.32, 0.2, 0.07), bagDark, 0, -0.1, -0.12, pack);
    mesh(new T.BoxGeometry(0.06, 0.03, 0.02), pink, 0, -0.01, -0.16, pack);
    var charm = new T.Group(); charm.position.set(0.16, -0.05, -0.13); pack.add(charm);
    mesh(new T.CylinderGeometry(0.004, 0.004, 0.08, 4), M(0xcccccc, 0.3, 0.6), 0, -0.04, 0, charm);
    mesh(new T.SphereGeometry(0.03, 10, 8), pink, -0.018, -0.09, 0, charm); mesh(new T.SphereGeometry(0.03, 10, 8), pink, 0.018, -0.09, 0, charm);
    var ch3 = mesh(new T.ConeGeometry(0.042, 0.05, 10), pink, 0, -0.115, 0, charm); ch3.rotation.z = Math.PI;
    var straps = new T.Group(); torso.add(straps);
    [-1, 1].forEach(function (s) { var st = mesh(new T.TorusGeometry(0.17, 0.02, 6, 20, Math.PI), bagDark, 0.17 * s, 0.52, -0.13, straps); st.rotation.y = Math.PI / 2; st.scale.set(1, 1.15, 1); });
    // tas ransel mini pink bermotif quilting (dengan pegangan & pengait perak)
    var pinkBag = new T.Group(); pinkBag.position.set(0, 0.22, -0.37); torso.add(pinkBag); pinkBag.visible = false;
    var qM = new T.MeshStandardMaterial({ map: PAT.quilt(), roughness: 0.55 }); qM.map.repeat.set(2, 2);
    var silver = M(0xD8D8DE, 0.25, 0.8), pinkS = M(0xF2B8C4, 0.5);
    mesh(new T.BoxGeometry(0.42, 0.38, 0.17), qM, 0, 0, 0, pinkBag);
    var flap = mesh(new T.BoxGeometry(0.43, 0.24, 0.03), qM, 0, 0.07, -0.095, pinkBag); flap.rotation.x = 0.06;
    [-1, 1].forEach(function (s) { mesh(new T.BoxGeometry(0.05, 0.08, 0.02), pinkS, 0.13 * s, -0.12, -0.1, pinkBag); mesh(new T.SphereGeometry(0.014, 8, 6), pinkS, 0.13 * s, -0.14, -0.115, pinkBag); });
    var handle = mesh(new T.TorusGeometry(0.09, 0.016, 8, 20, Math.PI), pinkS, 0, 0.19, 0, pinkBag);
    [-1, 1].forEach(function (s) {
      mesh(new T.SphereGeometry(0.018, 8, 6), silver, 0.15 * s, 0.2, -0.02, pinkBag);
      var st2 = mesh(new T.BoxGeometry(0.035, 0.5, 0.012), pinkS, 0.15 * s, 0.42, -0.05, pinkBag); st2.rotation.x = 0.35; st2.rotation.z = -0.15 * s;
    });
    var bagCharm = new T.Group(); bagCharm.position.set(-0.2, -0.02, -0.05); pinkBag.add(bagCharm);
    mesh(new T.CylinderGeometry(0.004, 0.004, 0.08, 4), silver, 0, -0.04, 0, bagCharm);
    mesh(new T.SphereGeometry(0.035, 10, 8), M(0x9C6B4E, 0.8), 0, -0.1, 0, bagCharm);

    // ---------- kepala & wajah ----------
    var head = new T.Group(); head.position.y = 1.42; body.add(head);
    var face = mesh(new T.SphereGeometry(0.42, 32, 24), skin, 0, 0, 0, head); face.scale.set(1, 0.95, 0.95);
    var eyes = {}, blush = [];
    [-1, 1].forEach(function (s) {
      var e = mesh(new T.SphereGeometry(0.07, 18, 14), eyeM, 0.15 * s, -0.02, 0.355, head); e.scale.set(0.85, 1.15, 0.5); eyes[s] = e;
      var h1 = new T.Mesh(new T.SphereGeometry(0.022, 8, 6), white); h1.position.set(0.15 * s + 0.022, 0.02, 0.39); head.add(h1); eyes['h' + s] = h1;
      var h2 = new T.Mesh(new T.SphereGeometry(0.01, 6, 6), white); h2.position.set(0.15 * s - 0.02, -0.05, 0.39); head.add(h2); eyes['k' + s] = h2;
      var b = new T.Mesh(new T.CircleGeometry(0.055, 16), blushM); b.position.set(0.25 * s, -0.12, 0.33); b.rotation.y = 0.55 * s; head.add(b); blush.push(b);
    });
    var mouth = mesh(new T.TorusGeometry(0.038, 0.014, 8, 16, Math.PI), lipM, 0, -0.16, 0.385, head); mouth.rotation.z = Math.PI;
    var mouthO = mesh(new T.SphereGeometry(0.035, 12, 10), M(0x8a2a44, 0.4), 0, -0.165, 0.38, head); mouthO.scale.set(1, 1.1, 0.5); mouthO.visible = false;
    var pout = mesh(new T.SphereGeometry(0.03, 12, 10), lipM, 0, -0.165, 0.39, head); pout.scale.set(1.2, 0.8, 0.6); pout.visible = false;
    var cheeks = {};
    [-1, 1].forEach(function (s) { var ck = mesh(new T.SphereGeometry(0.09, 16, 12), skin, 0.2 * s, -0.15, 0.27, head); ck.scale.set(1, 0.8, 0.6); ck.visible = false; cheeks[s] = ck; });

    var buns = {}, side = {}, hijabM = null, beanie = null, glasses = null, hijabPattern = null, maskG = null, brooch = null, longHijab = function () {};
    if (!nabila) {
      var hair = M(maruko ? 0x17151A : 0x9A6240, 0.42);
      var cap = mesh(new T.SphereGeometry(0.445, 32, 24, 0, Math.PI * 2, 0, Math.PI * 0.62), hair, 0, 0.02, -0.02, head); cap.rotation.x = -0.35;
      var backH = mesh(new T.SphereGeometry(0.43, 24, 18), hair, 0, -0.06, -0.09, head); backH.scale.set(maruko ? 1.12 : 1.02, maruko ? 0.82 : 0.95, 0.88);
      [[-0.12, 0.27, 0.34, 0.55, 1.6], [0.12, 0.33, 0.33, 0.35, 1.1], [0.3, 0.2, 0.25, 0.9, 0.8]].forEach(function (b) {
        var f = mesh(new T.SphereGeometry(0.15, 16, 12), hair, b[0], b[1], b[2], head); f.scale.set(b[4], 0.5, 0.5); f.rotation.z = b[3];
      });
      if (maruko) {
        // Rambut bob hitam pendek dengan poni membulat khas gaya chibi.
        var bob = mesh(new T.SphereGeometry(0.45, 28, 20), hair, 0, -0.12, -0.02, head); bob.scale.set(1.12, 0.9, 0.95);
        var fringe = mesh(new T.SphereGeometry(0.34, 24, 16), hair, 0, 0.2, 0.28, head); fringe.scale.set(1.18, 0.5, 0.5);
        [-1, 1].forEach(function (s) { var lock = mesh(new T.SphereGeometry(0.12, 14, 10), hair, 0.38 * s, -0.2, 0.18, head); lock.scale.set(0.7, 1.7, 0.7); });
        // Detail wajah dan potongan rambut bob untuk karakter Maruko.
        [-1, 1].forEach(function (s) {
          var brow = mesh(new T.SphereGeometry(0.055, 12, 8), hair, 0.15 * s, 0.105, 0.36, head);
          brow.rotation.z = -0.12 * s;
          brow.scale.set(1.7, 0.42, 0.45);
          var ear = mesh(new T.SphereGeometry(0.075, 14, 10), skin, 0.405 * s, -0.06, 0.02, head);
          ear.scale.set(0.55, 0.8, 0.55);
        });
        var nose = mesh(new T.SphereGeometry(0.026, 12, 10), M(0xE9A98F, 0.65), 0, -0.075, 0.405, head);
        nose.scale.set(0.8, 0.65, 0.55);
      } else [-1, 1].forEach(function (s) {
        var l = mesh(new T.SphereGeometry(0.1, 14, 10), hair, 0.38 * s, -0.38, -0.05, head); l.scale.set(0.75, 2.9, 0.9); l.rotation.z = 0.12 * s; side[s] = l;
        var l2 = mesh(new T.SphereGeometry(0.075, 12, 10), hair, 0.36 * s, -0.66, -0.02, head); l2.scale.set(0.8, 1.2, 0.9);
        var g = new T.Group(); g.position.set(0.27 * s, 0.33, -0.05); head.add(g); buns[s] = g;
        mesh(new T.SphereGeometry(0.15, 20, 16), hair, 0, 0.06, 0, g);
        var sc = mesh(new T.TorusGeometry(0.1, 0.035, 8, 20), pink, 0, -0.04, 0, g); sc.rotation.x = Math.PI / 2;
      });
    } else {
      // hijab: mahkota + kain samping dengan bukaan wajah, bingkai wajah, juntaian ke bahu
      hijabM = M(0xEFE6DA, 0.75); hijabM.side = T.DoubleSide;
      var hj = new T.Group(); head.add(hj);
      mesh(new T.SphereGeometry(0.465, 40, 16, 0, Math.PI * 2, 0, Math.PI * 0.3), hijabM, 0, 0.02, -0.03, hj);
      var OP = 0.62;
      mesh(new T.SphereGeometry(0.465, 40, 30, Math.PI / 2 + OP, Math.PI * 2 - 2 * OP, Math.PI * 0.3, Math.PI * 0.7), hijabM, 0, 0.02, -0.03, hj);
      var rim = mesh(new T.TorusGeometry(0.3, 0.04, 10, 40), hijabM, 0, -0.03, 0.3, hj); rim.scale.set(0.95, 1.18, 1);
      var drape = mesh(new T.CylinderGeometry(0.3, 0.44, 0.34, 32, 1, true), hijabM, 0, -0.46, -0.01, hj);
      var chin = mesh(new T.SphereGeometry(0.3, 24, 16), hijabM, 0, -0.43, 0.1, hj); chin.scale.set(1.05, 0.5, 0.75);
      hijabPattern = drape;
      var hijabDrape = drape, hijabChin = chin;
      // masker putih (bisa dipakai / dilepas)
      maskG = new T.Group(); maskG.position.set(0, -0.06, 0.2); head.add(maskG); maskG.visible = false;
      var maskM = M(0xFFFFFF, 0.9); maskM.emissive = new T.Color(0x4a4a4a); maskM.side = T.DoubleSide;
      var mm = mesh(new T.SphereGeometry(0.3, 28, 18, Math.PI * 0.12, Math.PI * 0.76, Math.PI * 0.5, Math.PI * 0.3), maskM, 0, 0, 0, maskG);
      mm.scale.set(1.05, 1.0, 0.85);
      var fold = mesh(new T.BoxGeometry(0.008, 0.16, 0.012), M(0xCFC8C0, 0.9), 0, -0.1, 0.245, maskG);
      
      // bros bunga pink di hijab
      brooch = new T.Group(); brooch.position.set(0.3, -0.08, 0.27); head.add(brooch); brooch.visible = false;
      for (var bp = 0; bp < 5; bp++) { var ba = bp / 5 * Math.PI * 2; mesh(new T.SphereGeometry(0.022, 8, 6), M(0xF7B7CC, 0.5), Math.cos(ba) * 0.025, Math.sin(ba) * 0.025, 0, brooch); }
      mesh(new T.SphereGeometry(0.016, 8, 6), M(0xFFE27A, 0.4), 0, 0, 0.01, brooch);
      longHijab = function (on) { hijabDrape.scale.set(on ? 1.12 : 1, on ? 1.9 : 1, on ? 1.12 : 1); hijabDrape.position.y = on ? -0.6 : -0.46; hijabChin.scale.set(on ? 1.15 : 1.05, 0.5, on ? 0.85 : 0.75); };
      // kacamata bulat
      glasses = new T.Group(); glasses.position.set(0, -0.02, 0.4); head.add(glasses);
      var frameM = M(0x2A2224, 0.3, 0.4);
      [-1, 1].forEach(function (s) {
        var r = new T.Mesh(new T.TorusGeometry(0.105, 0.011, 8, 32), frameM); r.position.x = 0.15 * s; glasses.add(r);
        var lens = new T.Mesh(new T.CircleGeometry(0.1, 24), new T.MeshStandardMaterial({ color: 0xffffff, transparent: true, opacity: 0.12, roughness: 0 }));
        lens.position.set(0.15 * s, 0, 0.002); glasses.add(lens);
        var arm = new T.Mesh(new T.BoxGeometry(0.012, 0.012, 0.36), frameM); arm.position.set(0.255 * s, 0.02, -0.17); arm.rotation.y = -0.12 * s; glasses.add(arm);
      });
      var bridge = new T.Mesh(new T.TorusGeometry(0.03, 0.009, 6, 12, Math.PI), frameM); bridge.position.y = 0.01; glasses.add(bridge);
      // beanie rajut
      beanie = new T.Group(); beanie.position.set(0, 0.16, -0.04); head.add(beanie);
      var bM = M(0xF4B6C8, 0.9);
      var bt = mesh(new T.SphereGeometry(0.49, 36, 24, 0, Math.PI * 2, 0, Math.PI * 0.5), bM, 0, 0, 0, beanie); bt.scale.set(1, 0.78, 1);
      var band = mesh(new T.CylinderGeometry(0.5, 0.49, 0.14, 40, 1, true), bM, 0, -0.04, 0, beanie); band.material.side = T.DoubleSide;
      for (var ri = 0; ri < 14; ri++) { var ra = ri / 14 * Math.PI * 2; var rib = mesh(new T.BoxGeometry(0.018, 0.13, 0.02), M(0xE9A4B8, 0.9), Math.sin(ra) * 0.505, -0.04, Math.cos(ra) * 0.505, beanie); rib.rotation.y = ra; }
      mesh(new T.SphereGeometry(0.035, 10, 8), M(0xffffff, 0.4), -0.36, -0.13, 0.25, beanie);
      beanie.visible = false;
    }

    // ---------- model baju Nabila ----------
    var OUTFITS = maruko ? [{ name: 'Seragam merah & rok kuning' }] : nabila ? [
      { name: 'Hoodie abu', hijab: 0xEFE6DA, top: 0xA9ADB5, dark: 0x8C9098, pants: 0x2E3448, zip: true },
      { name: 'Gamis lavender', hijab: 0xE9E0FA, top: 0xB7A6E6, dark: 0x9C88D6, skirt: true, long: true },
      { name: 'Jaket denim + rok', hijab: 0xF4E3DA, top: 0x6E93C7, dark: 0x557AAE, skirt: true, skirtCol: 0xEDE3CF, pleat: true, collar: true, beanie: true, flowerHijab: true },
      { name: 'Cardigan rajut', hijab: 0xF6EFE6, top: 0xE8D5B5, dark: 0xD2BC96, pants: 0x6B4A35, inner: true, knit: true },
      { name: 'Tunik batik', hijab: 0x3B2414, top: 0x8B5A2B, dark: 0x5E3A1A, pants: 0x2B2B2B, batik: true, skirt: true, short: true },
      { name: 'Atasan biru + tas pink', hijab: 0xD9CFC2, top: 0xB9CDE6, dark: 0x9FB7D6, pants: 0x3A3F4E, collar: true, pinkBag: true },
      { name: 'Sweater abu + masker', hijab: 0x1F2A44, top: 0xB5B7BC, dark: 0x9A9CA2, pants: 0x1F2A44, knitGray: true, mask: true },
      { name: 'Hijab putih + bros', hijab: 0xFBFAF7, top: 0xEADCC8, dark: 0xD8C6AC, skirt: true, long: true, longHijab: true, brooch: true }
    ] : [{ name: 'Hoodie mint' }];
    var cur = 0;
    function setOutfit(i) {
      if (!nabila) return;
      cur = (i + OUTFITS.length) % OUTFITS.length; var o = OUTFITS[cur];
      hijabM.color.setHex(o.hijab); hijabM.map = null;
      if (o.flowerHijab) { hijabM.map = PAT.flower('#F4E3DA'); hijabM.map.repeat.set(3, 2); hijabM.color.setHex(0xffffff); }
      hijabM.needsUpdate = true;
      top.map = null; top.color.setHex(o.top); topDark.color.setHex(o.dark);
      if (o.batik) { top.map = PAT.batik(); top.map.repeat.set(2, 1); top.color.setHex(0xffffff); }
      if (o.knit) { top.map = PAT.knit('#E8D5B5', '#D2BC96'); top.map.repeat.set(3, 2); top.color.setHex(0xffffff); }
      if (o.knitGray) { top.map = PAT.knit('#B5B7BC', '#9A9CA2'); top.map.repeat.set(3, 2); top.color.setHex(0xffffff); }
      top.needsUpdate = true;
      skirt.visible = !!o.skirt;
      if (o.skirt) {
        var m2 = o.skirtCol ? M(o.skirtCol, 0.8) : top;
        if (o.pleat) { m2.map = PAT.pleat('#EDE3CF', '#D9CDB4'); m2.map.repeat.set(4, 1); m2.color.setHex(0xffffff); }
        m2.side = T.DoubleSide; skirt.material = m2;
        skirt.scale.set(1, o.long ? 1.45 : o.short ? 0.75 : 1.2, 1);
        skirt.position.y = o.long ? -0.32 : o.short ? -0.13 : -0.26;
      }
      pants.color.setHex(o.pants || 0x2E3448);
      zipper.visible = !!o.zip; inner.visible = !!o.inner; collar.visible = !!o.collar;
      hoodBack.visible = !!o.zip;
      if (beanie) beanie.visible = !!o.beanie;
      pack.visible = !o.pinkBag; straps.visible = !o.pinkBag; pinkBag.visible = !!o.pinkBag;
      if (brooch) brooch.visible = !!o.brooch;
      longHijab(!!o.longHijab);
      setMask(!!o.mask);
    }
    var masked = false;
    function setMask(on) { masked = !!on && !!maskG; if (maskG) maskG.visible = masked; }
    setOutfit(0);
    if (maruko) {
      pack.visible = false; straps.visible = false; skirt.visible = true;
      skirt.material = M(0xF2C94C, 0.8); skirt.material.side = T.DoubleSide;
      skirt.scale.set(1, 0.9, 1); skirt.position.y = -0.2; hoodBack.visible = false;
      // Kerah putih dan garis lipit rok memberi siluet seragam sekolah yang lebih terbaca.
      collar.material = M(0xFFF8E8, 0.7); collar.visible = true;
      collar.scale.set(0.72, 0.72, 0.72); collar.position.y = 0.53; collar.position.z = 0.015;
      var pleatMat = M(0xD7A92F, 0.85);
      for (var pi = -2; pi <= 2; pi++) {
        var pleat = mesh(new T.BoxGeometry(0.012, 0.27, 0.012), pleatMat,
          pi * 0.105, -0.24, 0.365, torso);
        pleat.rotation.z = pi * 0.035;
      }
      // Kancing kecil pada bagian depan blus merah.
      var buttonMat = M(0xFFF3D7, 0.4);
      [-0.08, 0.04, 0.16].forEach(function (by) {
        mesh(new T.SphereGeometry(0.018, 10, 8), buttonMat, 0, by, 0.294, torso);
      });
    }

    // ---------- efek ----------
    var fxSprites = [];
    function emit(kind2, n, from) {
      for (var i = 0; i < n; i++) {
        var s = kind2 === 'heart' ? heartSprite() : kind2 === 'note' ? textSprite(i % 2 ? '♪' : '♫', '#7fe7ff') :
          kind2 === 'z' ? textSprite('Z', '#c9b8ff', 40) : textSprite('✦', '#ffe27a', 50);
        s.position.set((from ? from.x : 0) + (Math.random() - 0.5) * 0.5, (from ? from.y : 1.7) + Math.random() * 0.2, 0.35);
        s.scale.set(0.16, 0.16, 1); s.userData = { t: 0, d: i * 0.12 + Math.random() * 0.2, vx: (Math.random() - 0.5) * 0.5 };
        root.add(s); fxSprites.push(s);
      }
    }

    var blinkAt = 1.5, lastEmit = 0;
    function update(t, dt, act, actT) {
      var br = Math.sin(t * 2.2);
      torso.scale.set(1 + br * 0.012, 1 + br * 0.018, 1 + br * 0.012);
      head.position.y = 1.42 + br * 0.008;
      [-1, 1].forEach(function (s) { arms[s].rotation.set(0, 0, 0.18 * s); legs[s].rotation.set(0, 0, 0); });
      body.position.set(0, 0, 0); body.rotation.set(0, 0, 0); body.scale.set(1, 1, 1); head.rotation.set(0, 0, 0);
      thumb.visible = false; phone.visible = false; rose.visible = false; flash.material.opacity = 0;
      var pouting = false, shy = false, sleeping = false, openMouth = false;
      var calm = act === 'idle' || act === 'back';

      if (calm) { head.rotation.y = Math.sin(t * 0.7) * 0.18; head.rotation.z = Math.sin(t * 0.9) * 0.05; arms[1].rotation.x = Math.sin(t * 1.1) * 0.05; arms[-1].rotation.x = -Math.sin(t * 1.1) * 0.05; }
      if (act === 'wave') { arms[1].rotation.z = 2.5 + Math.sin(t * 10) * 0.35; head.rotation.z = -0.12; openMouth = true; }
      if (act === 'walk' || act === 'run') {
        var sp = act === 'run' ? 12 : 7, w = Math.sin(t * sp), a = act === 'run' ? 0.8 : 0.5;
        legs[1].rotation.x = w * a; legs[-1].rotation.x = -w * a; arms[1].rotation.x = -w * a; arms[-1].rotation.x = w * a;
        body.position.y = Math.abs(Math.cos(t * sp)) * (act === 'run' ? 0.07 : 0.04); if (act === 'run') body.rotation.x = 0.12;
      }
      if (act === 'jump') {
        var p = (actT % 1.1) / 1.1, hgt = p < 0.15 ? -0.05 * (p / 0.15) : p < 0.75 ? Math.sin((p - 0.15) / 0.6 * Math.PI) * 0.5 : 0;
        body.position.y = Math.max(hgt, -0.05);
        var sq = p < 0.15 ? 1 - p : p > 0.75 && p < 0.85 ? 0.92 : 1; body.scale.set(2 - sq, sq, 2 - sq);
        arms[1].rotation.z = hgt > 0.05 ? 2.2 : 0.18; arms[-1].rotation.z = hgt > 0.05 ? -2.2 : -0.18; openMouth = hgt > 0.05;
      }
      if (act === 'love') { arms[1].rotation.z = 1.2; arms[-1].rotation.z = -1.2; arms[1].rotation.x = -0.9; arms[-1].rotation.x = -0.9; head.rotation.x = -0.1 + Math.sin(t * 6) * 0.04; }
      if (act === 'dance') {
        var d = Math.sin(t * 6);
        body.rotation.z = d * 0.12; body.position.y = Math.abs(Math.sin(t * 6)) * 0.06; head.rotation.z = -d * 0.15;
        arms[1].rotation.z = 2.3 + Math.sin(t * 6) * 0.5; arms[-1].rotation.z = -2.3 + Math.sin(t * 6 + 1) * 0.5;
        legs[1].rotation.z = Math.max(0, d) * 0.3; legs[-1].rotation.z = Math.min(0, d) * 0.3; openMouth = true;
        if (t - lastEmit > 0.5) { lastEmit = t; emit('note', 1); }
      }
      if (act === 'selfie') {
        phone.visible = true; arms[1].rotation.x = -1.9; arms[1].rotation.z = 0.55; phone.rotation.set(-0.3, 0, 0);
        arms[-1].rotation.z = -2.6; arms[-1].rotation.x = -0.2; head.rotation.z = -0.18; head.rotation.y = 0.2; openMouth = true;
        var fl = actT % 1.6; flash.material.opacity = fl > 1.1 && fl < 1.25 ? 1 : 0;
        if (fl > 1.1 && fl < 1.12) emit('star', 3, { x: 0.3, y: 1.9 });
      }
      if (act === 'clap') {
        var c2 = Math.abs(Math.sin(t * 9));
        arms[1].rotation.x = -1.35; arms[-1].rotation.x = -1.35; arms[1].rotation.z = -0.15 + c2 * 0.45; arms[-1].rotation.z = 0.15 - c2 * 0.45;
        openMouth = true; body.position.y = c2 * 0.015;
        if (t - lastEmit > 0.45) { lastEmit = t; emit('star', 1, { x: 0, y: 1.2 }); }
      }
      if (act === 'shy') {
        shy = true; arms[1].rotation.x = -2.35; arms[-1].rotation.x = -2.35; arms[1].rotation.z = -0.45; arms[-1].rotation.z = 0.45;
        head.rotation.x = 0.22; head.rotation.y = Math.sin(t * 3) * 0.15; body.rotation.y = Math.sin(t * 2) * 0.1;
        if (t - lastEmit > 0.7) { lastEmit = t; emit('heart', 1); }
      }
      if (act === 'sleep') {
        sleeping = true; head.rotation.z = 0.35; head.rotation.x = 0.15; body.position.y = -0.03 + Math.sin(t * 1.4) * 0.01;
        arms[1].rotation.z = 0.08; arms[-1].rotation.z = -0.08;
        if (t - lastEmit > 0.9) { lastEmit = t; emit('z', 1, { x: 0.3, y: 1.85 }); }
      }
      if (act === 'hug') {
        var hgp = Math.min(1, actT / 0.8);
        arms[1].rotation.x = -1.4; arms[-1].rotation.x = -1.4;
        arms[1].rotation.z = 0.9 - hgp * 1.25; arms[-1].rotation.z = -0.9 + hgp * 1.25; body.rotation.x = 0.05 * hgp;
        head.rotation.z = Math.sin(t * 2) * 0.08; if (actT > 0.8 && t - lastEmit > 0.5) { lastEmit = t; emit('heart', 2, { x: 0, y: 1.3 }); }
      }
      if (act === 'look') {
        arms[1].rotation.x = -2.2; arms[1].rotation.z = 0.75;
        head.rotation.y = Math.sin(t * 1.2) * 0.6; head.rotation.x = -0.12; body.rotation.y = Math.sin(t * 1.2) * 0.15;
      }
      if (act === 'rose') {
        rose.visible = true; arms[1].rotation.x = -1.15; arms[1].rotation.z = 0.15; rose.rotation.x = 1.1;
        head.rotation.z = -0.15; head.rotation.y = 0.1; body.rotation.x = 0.06; openMouth = true;
        if (actT > 0.6 && t - lastEmit > 0.6) { lastEmit = t; emit('heart', 1, { x: 0.25, y: 1.4 }); }
      }
      if (act === 'thumb') { arms[1].rotation.z = 0.5; arms[1].rotation.x = -1.25; thumb.visible = true; head.rotation.z = -0.1; head.rotation.y = 0.12; openMouth = true; }
      if (act === 'pout') { pouting = true; head.rotation.z = 0.12; head.rotation.x = 0.06; arms[1].rotation.z = 0.35; arms[-1].rotation.z = -0.35; }

      // wajah
      [-1, 1].forEach(function (s) { cheeks[s].visible = pouting; var k = 1 + Math.sin(t * 5) * 0.08; cheeks[s].scale.set(k, 0.8 * k, 0.6 * k); });
      mouth.visible = !masked && !pouting && !openMouth; pout.visible = !masked && pouting; mouthO.visible = !masked && openMouth && !pouting;
      if (masked) [-1, 1].forEach(function (s) { cheeks[s].visible = false; });
      blush.forEach(function (b) { b.material.opacity = shy ? 0.9 : 0.5; b.scale.setScalar(shy ? 1.35 : 1); });
      var bl = sleeping || (t > blinkAt && t < blinkAt + 0.13); if (t > blinkAt + 0.13) blinkAt = t + 2 + Math.random() * 3;
      [-1, 1].forEach(function (s) { eyes[s].scale.y = bl ? 0.12 : 1.15; eyes['h' + s].visible = !bl; eyes['k' + s].visible = !bl; });
      // rambut, gantungan tas
      if (!nabila && !maruko) [-1, 1].forEach(function (s) { buns[s].rotation.z = Math.sin(t * 3 + s) * 0.06; side[s].rotation.z = 0.12 * s + Math.sin(t * 2.6 + s) * 0.08; });
      charm.rotation.z = Math.sin(t * 3.4) * 0.35 + (act === 'walk' || act === 'run' || act === 'dance' ? Math.sin(t * 7) * 0.4 : 0);
      // efek melayang
      for (var j = fxSprites.length - 1; j >= 0; j--) {
        var sp2 = fxSprites[j], u = sp2.userData; u.t += dt; if (u.t < u.d) { sp2.material.opacity = 0; continue; }
        var k2 = u.t - u.d; sp2.position.y += dt * 0.6; sp2.position.x += u.vx * dt;
        var sc = 0.15 + k2 * 0.08; sp2.scale.set(sc, sc, 1); sp2.material.opacity = Math.max(0, 1 - k2 / 1.6);
        if (k2 > 1.6) { root.remove(sp2); fxSprites.splice(j, 1); }
      }
    }

    return {
      group: root, height: 1.95, outfits: OUTFITS.map(function (o) { return o.name; }),
      setOutfit: setOutfit, getOutfit: function () { return cur; },
      setMask: setMask, hasMask: function () { return masked; }, canMask: !!nabila, emit: emit, update: update,
      parts: { head: head }
    };
  }

  global.YFChibi = { build: build };
})(window);
