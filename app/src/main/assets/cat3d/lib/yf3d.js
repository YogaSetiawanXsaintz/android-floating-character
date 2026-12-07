/*
 * YF3D: mesin karakter 3D Your Friends (dipakai karakter melayang & halaman preview).
 *
 * - Daftar hewan + nama animasi standar: Idle, Walk, Trot, Run, Sit, Meow, Jump, Eat, Look, Sound.
 * - Bingkai otomatis: seluruh badan selalu masuk, juga saat hewan menghadap samping.
 * - Menghadap arah gerak (setFacing), menoleh sendiri saat diam, Putar 360°, mode Lihat 3D.
 * - Gerak buatan (prosedural) untuk model tanpa animasi (bebek) atau efek yang tidak ada di model.
 * Model lokal dimuat dari /yf-local/ (dilayani dari assets APK oleh WebView).
 */
var YF3D = (function () {
  'use strict';
  var LOCAL = '/yf-local/models/';
  var ANIMALS = {
    cat:   { name: 'Kucing', url: 'https://vinish-models.pages.dev/cats/orange-tabby.glb', yaw: 0,
             fx: ['Idle', 'Walk', 'Trot', 'Run', 'Sit', 'Meow'], sound: 'Meong!',
             credit: 'Model “Orange Tabby” oleh vinish.dev · CC BY 4.0' },
    pug:   { name: 'Anjing Pug', url: LOCAL + 'pug.glb', yaw: 0, fx: ['Idle', 'Walk', 'Run', 'Jump', 'Sound'], sound: 'Guk guk!' },
    fox:   { name: 'Rubah', url: LOCAL + 'fox.glb', yaw: 0, fx: ['Idle', 'Look', 'Walk', 'Run', 'Jump', 'Eat'], sound: 'Yip!' },
    pig:   { name: 'Babi', url: LOCAL + 'pig.glb', yaw: 0, fx: ['Idle', 'Walk', 'Run', 'Jump', 'Sound'], sound: 'Oink oink!' },
    llama: { name: 'Llama', url: LOCAL + 'llama.glb', yaw: 0, fx: ['Idle', 'Walk', 'Run', 'Jump', 'Sound'], sound: 'Mmmh!' },
    cow:   { name: 'Sapi', url: LOCAL + 'cow.glb', yaw: 0, fx: ['Idle', 'Walk', 'Run', 'Jump', 'Sound'], sound: 'Mooo!' },
    horse: { name: 'Kuda', url: LOCAL + 'horse.glb', yaw: 0, fx: ['Idle', 'Walk', 'Run', 'Jump', 'Sound'], sound: 'Hiiih!' },
    duck:  { name: 'Bebek', builtin: 'duck', yaw: 0, fx: ['Idle', 'Walk', 'Run', 'Jump', 'Sound'], sound: 'Kwek kwek!', procedural: true }
  };
  var ORDER = ['cat', 'pug', 'fox', 'pig', 'llama', 'cow', 'horse', 'duck'];
  var LABELS = { Idle: 'Diam', Walk: 'Jalan', Trot: 'Lari kecil', Run: 'Lari', Sit: 'Duduk', Meow: 'Meong',
                 Jump: 'Lompat', Eat: 'Makan', Look: 'Mengintai', Sound: 'Bersuara' };
  var CREDITS = 'Hewan ternak, rubah: Quaternius (CC0) · Bebek: dibuat Your Friends · ' +
                'Kucing: “Orange Tabby” vinish.dev (CC BY 4.0) · three.js (MIT)';

  /** Bebek low-poly buatan sendiri (tanpa file model). Menghadap +Z. */
  function buildDuck() {
    var M = function (c, r) { return new THREE.MeshStandardMaterial({ color: c, roughness: r || 0.6, flatShading: true }); };
    var yellow = M(0xF2B705), orange = M(0xF26B0F), dark = M(0x1d1d1d), white = M(0xffffff, 0.3);
    var g = new THREE.Group(), p = {};
    var body = new THREE.Mesh(new THREE.SphereGeometry(0.5, 14, 10), yellow);
    body.scale.set(1, 0.85, 1.25); body.position.y = 0.55; g.add(body);
    var tail = new THREE.Mesh(new THREE.ConeGeometry(0.18, 0.35, 8), yellow);
    tail.position.set(0, 0.78, -0.62); tail.rotation.x = -2.2; g.add(tail);
    var head = new THREE.Group(); head.position.set(0, 1.1, 0.38); g.add(head); p.head = head;
    head.add(new THREE.Mesh(new THREE.SphereGeometry(0.34, 14, 10), yellow));
    var beakTop = new THREE.Mesh(new THREE.BoxGeometry(0.26, 0.07, 0.28), orange);
    beakTop.position.set(0, -0.02, 0.38); head.add(beakTop);
    var beakLow = new THREE.Mesh(new THREE.BoxGeometry(0.22, 0.05, 0.22), orange);
    beakLow.position.set(0, -0.09, 0.35); head.add(beakLow); p.beakLow = beakLow;
    [-1, 1].forEach(function (s) {
      var eye = new THREE.Mesh(new THREE.SphereGeometry(0.065, 10, 8), dark); eye.position.set(0.15 * s, 0.1, 0.27); head.add(eye);
      var shine = new THREE.Mesh(new THREE.SphereGeometry(0.022, 6, 6), white); shine.position.set(0.16 * s, 0.13, 0.33); head.add(shine);
      var wing = new THREE.Mesh(new THREE.SphereGeometry(0.28, 10, 8), yellow);
      wing.scale.set(0.35, 0.7, 1.1); wing.position.set(0.48 * s, 0.6, -0.05); g.add(wing); p['wing' + s] = wing;
      var legG = new THREE.Group(); legG.position.set(0.18 * s, 0.22, 0.05); g.add(legG); p['leg' + s] = legG;
      var leg = new THREE.Mesh(new THREE.CylinderGeometry(0.035, 0.035, 0.24, 6), orange); leg.position.y = -0.1; legG.add(leg);
      var foot = new THREE.Mesh(new THREE.BoxGeometry(0.2, 0.04, 0.24), orange); foot.position.set(0, -0.22, 0.08); legG.add(foot);
    });
    g.userData.parts = p;
    return g;
  }

  /**
   * opts: { el, animal, orbit (bool, untuk preview), background (hex|null),
   *         onReady(api), onError(msg), onProgress(pct), margin (default 1.08) }
   */
  function create(opts) {
    var info = ANIMALS[opts.animal] || ANIMALS.cat;
    var el = opts.el;
    var W = function () { return Math.max(1, el.clientWidth || window.innerWidth); };
    var H = function () { return Math.max(1, el.clientHeight || window.innerHeight); };

    var scene = new THREE.Scene();
    if (opts.background != null) scene.background = new THREE.Color(opts.background);
    var camera = new THREE.PerspectiveCamera(32, W() / H(), 0.01, 200);
    var renderer = new THREE.WebGLRenderer({ antialias: true, alpha: opts.background == null });
    renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, opts.orbit ? 2 : 1.5));
    renderer.setSize(W(), H());
    if (opts.background == null) renderer.setClearColor(0x000000, 0);
    renderer.outputEncoding = THREE.sRGBEncoding;
    renderer.toneMapping = THREE.ACESFilmicToneMapping;
    renderer.toneMappingExposure = 1.1;
    el.appendChild(renderer.domElement);
    scene.add(new THREE.HemisphereLight(0xffffff, 0x55566a, 2.0));
    var key = new THREE.DirectionalLight(0xffffff, 2.6); key.position.set(2, 4, 3); scene.add(key);
    var fill = new THREE.DirectionalLight(0xffb36b, 1.0); fill.position.set(-3, 1, -2); scene.add(fill);

    // root: arah hadap & putaran | hop: lompatan/goyangan buatan | model
    var root = new THREE.Group(); scene.add(root);
    var hop = new THREE.Group(); root.add(hop);
    var orbit = null;
    if (opts.orbit && THREE.OrbitControls) {
      orbit = new THREE.OrbitControls(camera, renderer.domElement);
      orbit.enableDamping = true; orbit.enablePan = false; orbit.maxPolarAngle = Math.PI * 0.85;
    }

    var mixer = null, actions = {}, active = null, model = null, size = null, ready = false;
    var state = {
      facing: 0, facingAt: 0, yaw: 0, spinFrom: null, spinAt: 0,
      viewYaw: 0, viewPitch: 0, viewing: false,
      fx: 'Idle', fxAt: 0, hopUntil: 0
    };

    var sideAmt = 0; // 0 = menghadap depan, 1 = menghadap samping
    function fit() {
      if (!size) return;
      var t = Math.tan(THREE.MathUtils.degToRad(camera.fov / 2));
      var aspect = camera.aspect;
      // Lebar yang terlihat tergantung arah hadap: depan = lebar badan, samping = panjang badan.
      // Preview (bisa diputar bebas) selalu memakai yang terbesar.
      var horiz = opts.orbit ? Math.max(size.x, size.z) : size.x + (Math.max(size.x, size.z) - size.x) * sideAmt;
      var dH = (size.y / 2) / t;
      var dW = (horiz / 2) / (t * aspect);
      // + setengah kedalaman badan: bagian terdekat ke kamera tampak paling besar
      var dist = Math.max(dH, dW) * (opts.margin || 1.1) + Math.max(size.x, size.z) / 2;
      camera.position.set(0, size.y * 0.12, dist);
      camera.lookAt(0, 0, 0);
      camera.near = dist / 100; camera.far = dist * 10;
      camera.updateProjectionMatrix();
      if (orbit) { orbit.target.set(0, 0, 0); orbit.minDistance = dist * 0.5; orbit.maxDistance = dist * 2.2; orbit.update(); }
    }

    /** Bagian layar (0..1) yang ditempati badan hewan, termasuk saat menghadap samping. */
    function bounds() {
      if (!size) return { left: 0.15, top: 0.15, right: 0.15, bottom: 0.15 };
      var horiz = size.x, pts = [], x0 = 1, x1 = 0, y0 = 1, y1 = 0;
      [-1, 1].forEach(function (sx) { [-1, 1].forEach(function (sy) { [-1, 1].forEach(function (sz) {
        pts.push(new THREE.Vector3(sx * horiz / 2, sy * size.y / 2, sz * size.z / 2));
      }); }); });
      camera.updateMatrixWorld();
      pts.forEach(function (p) {
        p.project(camera);
        var x = (p.x + 1) / 2, y = (1 - p.y) / 2;
        x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = Math.max(y1, y);
      });
      var c = function (v) { return Math.max(0, Math.min(0.45, v)); };
      return { left: c(x0), top: c(y0), right: c(1 - x1), bottom: c(1 - y1) };
    }

    function clipFor(name) {
      if (actions[name]) return name;
      var map = { Trot: 'Run', Look: 'Idle', Eat: 'Idle', Sit: 'Idle', Meow: 'Idle', Sound: 'Idle', Jump: 'Idle' };
      var alt = map[name];
      if (alt && actions[alt]) return alt;
      return actions.Idle ? 'Idle' : Object.keys(actions)[0];
    }

    function play(name) {
      state.fx = name; state.fxAt = performance.now();
      if (name === 'Jump' && !actions.Jump) state.hopUntil = performance.now() + 900;
      if (name === 'Sound' || name === 'Meow' && !actions.Meow) state.hopUntil = performance.now() + 500;
      if (!mixer) return;
      var c = clipFor(name);
      var a = actions[c];
      if (!a) return;
      a.reset().fadeIn(0.18).play();
      if (active && active !== a) active.fadeOut(0.18);
      active = a;
    }

    function onModel(scn, anims) {
      model = scn;
      var box = new THREE.Box3().setFromObject(model);
      size = box.getSize(new THREE.Vector3());
      var center = box.getCenter(new THREE.Vector3());
      model.position.sub(center);
      hop.add(model);
      if (anims && anims.length) {
        mixer = new THREE.AnimationMixer(model);
        anims.forEach(function (clip) { actions[clip.name] = mixer.clipAction(clip); });
      }
      fit();
      ready = true;
      play('Idle');
      if (opts.onReady) opts.onReady(api);
    }
    if (info.builtin === 'duck') {
      setTimeout(function () { onModel(buildDuck(), null); }, 0);
    } else new THREE.GLTFLoader().load(info.url, function (gltf) { onModel(gltf.scene, gltf.animations); }, function (xhr) {
      if (opts.onProgress && xhr.total > 0) opts.onProgress(Math.round(xhr.loaded / xhr.total * 100));
    }, function (err) {
      if (window.console) console.error('Model 3D gagal dimuat', err);
      if (opts.onError) opts.onError('Model gagal dimuat. Periksa koneksi lalu coba lagi.');
    });

    var clock = new THREE.Clock(), t = 0, alive = true;
    function frame() {
      if (!alive) return;
      requestAnimationFrame(frame);
      var dt = Math.min(clock.getDelta(), 0.05); t += dt;
      var now = performance.now();
      if (mixer) mixer.update(dt);

      // ---- Arah hadap ----
      var target;
      if (state.spinFrom !== null) {
        var p = Math.min(1, (now - state.spinAt) / 1800);
        state.yaw = state.spinFrom + p * Math.PI * 2;
        if (p >= 1) { state.spinFrom = null; state.yaw = state.yaw % (Math.PI * 2); }
      } else {
        var moving = state.facing !== 0 && now - state.facingAt < 1200;
        if (moving) target = state.facing * Math.PI / 2;
        else if (state.fx === 'Idle' || state.fx === 'Look') target = Math.sin(t * 0.55) * (state.fx === 'Look' ? 0.9 : 0.55); // menoleh sendiri
        else target = 0;
        if (orbit) target = moving ? target : 0;
        state.yaw += (target - state.yaw) * Math.min(1, dt * 6);
      }
      // ---- Mode Lihat 3D: kembali pelan ke depan setelah selesai ----
      if (!state.viewing) { state.viewYaw *= 0.9; state.viewPitch *= 0.9; }
      root.rotation.set(state.viewPitch, state.yaw + state.viewYaw + info.yaw, 0);
      // Kamera mundur pelan saat badan menyamping (supaya ekor/kepala tidak terpotong)
      if (!orbit && size) {
        var want = Math.min(1, Math.abs(Math.sin(state.yaw + state.viewYaw)) + Math.abs(state.viewPitch) * 0.5);
        if (Math.abs(want - sideAmt) > 0.01) { sideAmt += (want - sideAmt) * Math.min(1, dt * 5); fit(); }
      }

      // ---- Gerak buatan ----
      var h = size ? size.y : 1;
      hop.position.set(0, 0, 0); hop.rotation.set(0, 0, 0); hop.scale.set(1, 1, 1);
      if (now < state.hopUntil) {
        var dur = state.fx === 'Jump' ? 900 : 500;
        var q = 1 - (state.hopUntil - now) / dur;
        hop.position.y = Math.sin(Math.max(0, Math.min(1, q)) * Math.PI) * h * (state.fx === 'Jump' ? 0.35 : 0.15);
      }
      var dp = model && model.userData.parts;
      if (dp) {
        var sp2 = state.fx === 'Walk' ? 9 : state.fx === 'Run' ? 16 : 0;
        dp.leg1.rotation.x = sp2 ? Math.sin(t * sp2) * 0.6 : 0;
        dp['leg-1'].rotation.x = sp2 ? -Math.sin(t * sp2) * 0.6 : 0;
        var flap = (state.fx === 'Run' || now < state.hopUntil) ? Math.sin(t * 22) * 0.6 : Math.sin(t * 2) * 0.05;
        dp.wing1.rotation.z = -Math.abs(flap); dp['wing-1'].rotation.z = Math.abs(flap);
        dp.beakLow.position.y = state.fx === 'Sound' && now - state.fxAt < 1200 ? -0.09 - Math.abs(Math.sin(t * 14)) * 0.07 : -0.09;
        dp.head.rotation.y = state.fx === 'Idle' ? Math.sin(t * 1.3) * 0.3 : 0;
      }
      if (info.procedural || !mixer) {
        var spd = state.fx === 'Walk' ? 9 : state.fx === 'Run' ? 16 : 0;
        if (spd) { // jalan bergoyang khas bebek
          hop.rotation.z = Math.sin(t * spd) * 0.16;
          hop.position.y += Math.abs(Math.sin(t * spd)) * h * 0.04;
        } else {
          hop.scale.y = 1 + Math.sin(t * 2.2) * 0.02; // bernapas
          hop.rotation.x = state.fx === 'Sound' ? -Math.abs(Math.sin(t * 18)) * 0.12 : 0;
        }
      }
      if (orbit) orbit.update();
      renderer.render(scene, camera);
    }
    frame();

    function resize() {
      camera.aspect = W() / H(); camera.updateProjectionMatrix();
      renderer.setSize(W(), H()); fit();
    }
    window.addEventListener('resize', resize);

    var api = {
      info: info,
      play: play,
      /** -1 = menghadap kiri, 1 = kanan, 0 = depan. Panggil berulang selama bergerak. */
      setFacing: function (d) { state.facing = d; state.facingAt = performance.now(); },
      spin: function () { state.spinFrom = state.yaw; state.spinAt = performance.now(); },
      /** Mode Lihat 3D: geser memutar hewan. */
      view: function (dx, dy) {
        state.viewing = true;
        state.viewYaw += dx * 0.012;
        state.viewPitch = Math.max(-0.5, Math.min(0.9, state.viewPitch + dy * 0.008));
      },
      endView: function () { state.viewing = false; },
      bounds: bounds,
      isReady: function () { return ready; },
      /** Hentikan & bersihkan (dipakai saat berganti hewan di halaman preview). */
      destroy: function () {
        alive = false;
        window.removeEventListener('resize', resize);
        if (orbit) orbit.dispose();
        renderer.dispose();
        if (renderer.domElement.parentNode) renderer.domElement.parentNode.removeChild(renderer.domElement);
      }
    };
    return api;
  }

  return { ANIMALS: ANIMALS, ORDER: ORDER, LABELS: LABELS, CREDITS: CREDITS, create: create };
})();
