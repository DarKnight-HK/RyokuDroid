import 'dart:async';
import 'dart:convert';
import 'dart:math';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'native.dart';
import 'settings.dart';
import 'theme.dart';
import 'widgets.dart';

enum SecretKind { pin, password, pattern }

/// 隠 — hidden apps behind a gesture and a secret.
/// Only a salted PBKDF2 hash of the secret is stored, never the secret.
class VaultCfg {
  const VaultCfg({this.kind = SecretKind.pin, this.hash, this.salt, this.gestures = const {}});
  final SecretKind kind;
  final String? hash;
  final String? salt;
  final Set<String> gestures;

  bool get armed => hash != null && salt != null;

  VaultCfg copy({SecretKind? kind, String? hash, String? salt, Set<String>? gestures}) => VaultCfg(
    kind: kind ?? this.kind,
    hash: hash ?? this.hash,
    salt: salt ?? this.salt,
    gestures: gestures ?? this.gestures,
  );

  Map<String, dynamic> toJson() => {'kind': kind.name, 'hash': hash, 'salt': salt, 'g': gestures.toList()};

  static VaultCfg fromJson(Map<String, dynamic> j) => VaultCfg(
    kind: SecretKind.values.asNameMap()[j['kind']] ?? SecretKind.pin,
    hash: j['hash'] as String?,
    salt: j['salt'] as String?,
    gestures: {...(j['g'] as List? ?? const []).cast<String>()},
  );
}

class Vault {
  static const gestureNames = {
    'triple': 'triple tap',
    'two_up': 'two-finger swipe up',
    'two_down': 'two-finger swipe down',
    'three_tap': 'three-finger tap',
    'two_hold': 'two-finger hold',
  };

  static final cfg = ValueNotifier<VaultCfg>(const VaultCfg());
  static int _fails = 0;
  static DateTime _lockedUntil = DateTime(0);

  static Future<void> load() async {
    final raw = (await SharedPreferences.getInstance()).getString('vault');
    if (raw == null) return;
    try {
      cfg.value = VaultCfg.fromJson(jsonDecode(raw));
    } catch (_) {}
  }

  static Future<void> save(VaultCfg v) async {
    cfg.value = v;
    await (await SharedPreferences.getInstance()).setString('vault', jsonEncode(v.toJson()));
  }

  static Future<void> setSecret(SecretKind kind, String secret) async {
    final rnd = Random.secure();
    final salt = base64Encode(List.generate(16, (_) => rnd.nextInt(256)));
    await save(cfg.value.copy(kind: kind, salt: salt, hash: await Native.hash(secret, salt)));
  }

  /// Seconds left in a lockout after repeated wrong guesses, 0 if none.
  static int get lockedFor => max(0, _lockedUntil.difference(DateTime.now()).inSeconds + 1);

  static Future<bool> check(String secret) async {
    final c = cfg.value;
    if (!c.armed || lockedFor > 0) return false;
    final ok = await Native.hash(secret, c.salt!) == c.hash;
    if (ok) {
      _fails = 0;
    } else if (++_fails >= 5) {
      _fails = 0;
      _lockedUntil = DateTime.now().add(const Duration(seconds: 30));
    }
    return ok;
  }
}

// ---------------------------------------------------------------- gestures

/// Watches raw pointers for the vault gestures. A [Listener] takes no part in
/// the gesture arena, so it adds no delay to taps, drags or long-presses.
class VaultGestures extends StatefulWidget {
  const VaultGestures({super.key, required this.onTrigger, required this.child});
  final VoidCallback onTrigger;
  final Widget child;
  @override
  State<VaultGestures> createState() => _VaultGesturesState();
}

class _VaultGesturesState extends State<VaultGestures> {
  final _start = <int, Offset>{};
  final _pos = <int, Offset>{};
  int _live = 0, _max = 0;
  DateTime _t0 = DateTime(0);
  Timer? _hold;
  bool _fired = false;
  final _taps = <DateTime>[];
  Offset? _lastTap;

  Set<String> get _on => Vault.cfg.value.armed ? Vault.cfg.value.gestures : const {};

  double get _moved {
    var m = 0.0;
    for (final k in _start.keys) {
      m = max(m, (_pos[k]! - _start[k]!).distance);
    }
    return m;
  }

  void _fire(String id) {
    if (_fired || !_on.contains(id)) return;
    _fired = true;
    HapticFeedback.mediumImpact();
    widget.onTrigger();
  }

  void _down(PointerDownEvent e) {
    if (_on.isEmpty) return;
    if (_live == 0) {
      _start.clear();
      _pos.clear();
      _max = 0;
      _fired = false;
      _t0 = DateTime.now();
    }
    _live++;
    _max = max(_max, _live);
    _start[e.pointer] = _pos[e.pointer] = e.position;
    _hold?.cancel();
    if (_live == 2 && _on.contains('two_hold')) {
      _hold = Timer(const Duration(milliseconds: 650), () {
        if (_live == 2 && _max == 2 && _moved < 24) _fire('two_hold');
      });
    }
  }

  void _move(PointerMoveEvent e) {
    if (!_start.containsKey(e.pointer)) return;
    _pos[e.pointer] = e.position;
  }

  void _up(PointerEvent e) {
    if (!_start.containsKey(e.pointer) || _live == 0) return;
    _pos[e.pointer] = e.position;
    if (--_live > 0) return;
    _hold?.cancel();
    final dur = DateTime.now().difference(_t0).inMilliseconds;
    final moved = _moved;
    if (_max == 2) {
      final d = [for (final k in _start.keys) _pos[k]! - _start[k]!];
      if (d.every((v) => v.dy < -90 && v.dy.abs() > v.dx.abs())) _fire('two_up');
      if (d.every((v) => v.dy > 90 && v.dy.abs() > v.dx.abs())) _fire('two_down');
    } else if (_max == 3 && dur < 450 && moved < 30) {
      _fire('three_tap');
    } else if (_max == 1 && dur < 250 && moved < 20) {
      final now = DateTime.now(), at = _start.values.first;
      if (_taps.isNotEmpty &&
          (now.difference(_taps.last).inMilliseconds > 420 || _lastTap == null || (at - _lastTap!).distance > 80)) {
        _taps.clear();
      }
      _taps.add(now);
      _lastTap = at;
      if (_taps.length >= 3) {
        _taps.clear();
        _fire('triple');
      }
    } else {
      _taps.clear();
    }
  }

  @override
  void dispose() {
    _hold?.cancel();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) =>
      Listener(onPointerDown: _down, onPointerMove: _move, onPointerUp: _up, onPointerCancel: _up, child: widget.child);
}

// ---------------------------------------------------------------- secret entry

/// Full-screen secret prompt. Resolves true only on a correct secret.
Future<bool> askSecret(BuildContext context, {String title = 'vault'}) async {
  final kind = Vault.cfg.value.kind;
  final ok = await Navigator.of(context).push<bool>(
    _route(
      _SecretScreen(
        title: title,
        kind: kind,
        hint: 'enter your ${kind.name}',
        submit: (s) async {
          if (await Vault.check(s)) return null;
          final wait = Vault.lockedFor;
          return wait > 0 ? 'too many tries · wait ${wait}s' : 'wrong ${kind.name}';
        },
        pop: true,
      ),
    ),
  );
  return ok ?? false;
}

/// Set or change the secret. Changing needs the current one first.
Future<bool> setupSecret(BuildContext context) async {
  if (Vault.cfg.value.armed && !await askSecret(context, title: 'current secret')) return false;
  if (!context.mounted) return false;
  final kind = await showModalBottomSheet<SecretKind>(
    context: context,
    backgroundColor: Colors.transparent,
    builder: (ctx) {
      final p = Pal.of(ctx);
      return Padding(
        padding: EdgeInsets.fromLTRB(14, 0, 14, MediaQuery.paddingOf(ctx).bottom + 14),
        child: Panel(
          alpha: 0.94,
          padding: const EdgeInsets.all(16),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              const Eyebrow('secret type'),
              const SizedBox(height: 8),
              for (final (k, g) in [(SecretKind.pin, '数'), (SecretKind.password, '字'), (SecretKind.pattern, '紋')])
                InkWell(
                  onTap: () => Navigator.pop(ctx, k),
                  child: Padding(
                    padding: const EdgeInsets.symmetric(vertical: 14),
                    child: Row(
                      children: [
                        SizedBox(
                          width: 32,
                          child: Text(g, style: R.jp(16, color: p.primary)),
                        ),
                        Text(k.name, style: R.mono(14, color: p.fg)),
                      ],
                    ),
                  ),
                ),
            ],
          ),
        ),
      );
    },
  );
  if (kind == null || !context.mounted) return false;
  String? first;
  final done = await Navigator.of(context).push<bool>(
    _route(
      StatefulBuilder(
        builder: (ctx, set) => _SecretScreen(
          key: ValueKey(first == null),
          title: first == null ? 'new ${kind.name}' : 'confirm ${kind.name}',
          kind: kind,
          hint: first == null ? _rule(kind) : 'once more',
          submit: (s) async {
            final bad = _check(kind, s);
            if (bad != null) return bad;
            if (first == null) {
              set(() => first = s);
              return '';
            }
            if (s != first) {
              set(() => first = null);
              return "didn't match · start over";
            }
            await Vault.setSecret(kind, s);
            return null;
          },
          pop: true,
        ),
      ),
    ),
  );
  return done ?? false;
}

String _rule(SecretKind k) => switch (k) {
  SecretKind.pin => 'at least 4 digits',
  SecretKind.password => 'at least 4 characters',
  SecretKind.pattern => 'connect at least 4 dots',
};

String? _check(SecretKind k, String s) => switch (k) {
  SecretKind.pattern => s.split('-').length < 4 ? 'connect at least 4 dots' : null,
  _ => s.length < 4 ? _rule(k) : null,
};

PageRoute<bool> _route(Widget child) => PageRouteBuilder<bool>(
  transitionDuration: const Duration(milliseconds: 200),
  pageBuilder: (_, a, _) => SlideTransition(
    position: Tween(
      begin: const Offset(0, 0.06),
      end: Offset.zero,
    ).animate(CurvedAnimation(parent: a, curve: Curves.easeOutCubic)),
    child: child,
  ),
);

/// [submit] returns null on success (screen pops true), '' to just clear the
/// input, or a message to show.
class _SecretScreen extends StatefulWidget {
  const _SecretScreen({
    super.key,
    required this.title,
    required this.kind,
    required this.hint,
    required this.submit,
    required this.pop,
  });
  final String title, hint;
  final SecretKind kind;
  final Future<String?> Function(String) submit;
  final bool pop;
  @override
  State<_SecretScreen> createState() => _SecretScreenState();
}

class _SecretScreenState extends State<_SecretScreen> {
  String entry = '';
  String? msg;
  bool busy = false;
  final text = TextEditingController();
  final patternKey = GlobalKey<_PatternState>();

  @override
  void dispose() {
    text.dispose();
    super.dispose();
  }

  Future<void> _go(String s) async {
    if (busy) return;
    setState(() => busy = true);
    final r = await widget.submit(s);
    if (!mounted) return;
    if (r == null) {
      Navigator.pop(context, true);
      return;
    }
    if (r.isNotEmpty) HapticFeedback.heavyImpact();
    setState(() {
      busy = false;
      msg = r.isEmpty ? null : r;
      entry = '';
      text.clear();
    });
    patternKey.currentState?.clear();
  }

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    return Scaffold(
      backgroundColor: p.bg,
      body: Padding(
        padding: EdgeInsets.fromLTRB(28, safeTop(context) + 40, 28, MediaQuery.paddingOf(context).bottom + 24),
        child: Column(
          children: [
            Text('隠', style: R.jp(40, color: p.primary)),
            const SizedBox(height: 12),
            Text(widget.title.toUpperCase(), style: R.eyebrow(p.fg, 1.3)),
            const SizedBox(height: 8),
            Text(msg ?? widget.hint, style: R.mono(12, color: msg == null ? p.muted : p.urgent)),
            const Spacer(),
            switch (widget.kind) {
              SecretKind.pin => _pin(p),
              SecretKind.password => _password(p),
              SecretKind.pattern => _Pattern(key: patternKey, onDone: _go),
            },
            const Spacer(),
          ],
        ),
      ),
    );
  }

  Widget _pin(Pal p) {
    Widget key(String k) => Expanded(
      child: InkWell(
        borderRadius: BorderRadius.circular(R.radius),
        onTap: () {
          HapticFeedback.selectionClick();
          if (k == '⌫') {
            if (entry.isNotEmpty) setState(() => entry = entry.substring(0, entry.length - 1));
          } else if (k == '↵') {
            _go(entry);
          } else if (entry.length < 16) {
            setState(() => entry += k);
          }
        },
        child: SizedBox(
          height: 68,
          child: Center(
            child: Text(k, style: R.mono(24, color: k.length == 1 && k != '⌫' && k != '↵' ? p.fg : p.primary)),
          ),
        ),
      ),
    );
    return Column(
      children: [
        SizedBox(
          height: 24,
          child: Row(
            mainAxisAlignment: MainAxisAlignment.center,
            children: [
              for (var i = 0; i < max(4, entry.length); i++)
                Container(
                  width: 12,
                  height: 12,
                  margin: const EdgeInsets.symmetric(horizontal: 6),
                  decoration: BoxDecoration(
                    shape: BoxShape.circle,
                    color: i < entry.length ? p.primary : Colors.transparent,
                    border: Border.all(color: p.muted),
                  ),
                ),
            ],
          ),
        ),
        const SizedBox(height: 28),
        for (final row in const [
          ['1', '2', '3'],
          ['4', '5', '6'],
          ['7', '8', '9'],
          ['⌫', '0', '↵'],
        ])
          Row(children: [for (final k in row) key(k)]),
      ],
    );
  }

  Widget _password(Pal p) => TextField(
    controller: text,
    autofocus: true,
    obscureText: true,
    textAlign: TextAlign.center,
    style: R.mono(18, color: p.fg),
    cursorColor: p.primary,
    decoration: InputDecoration(
      enabledBorder: UnderlineInputBorder(borderSide: BorderSide(color: p.muted)),
      focusedBorder: UnderlineInputBorder(borderSide: BorderSide(color: p.primary)),
    ),
    onSubmitted: _go,
  );
}

/// 3×3 pattern: drag through dots, released → "0-4-8-…".
class _Pattern extends StatefulWidget {
  const _Pattern({super.key, required this.onDone});
  final ValueChanged<String> onDone;
  @override
  State<_Pattern> createState() => _PatternState();
}

class _PatternState extends State<_Pattern> {
  final seq = <int>[];
  Offset? finger;

  void clear() => setState(() {
    seq.clear();
    finger = null;
  });

  Offset _dot(int i, double s) => Offset((i % 3 + 0.5) * s / 3, (i ~/ 3 + 0.5) * s / 3);

  void _hit(Offset at, double s) {
    finger = at;
    for (var i = 0; i < 9; i++) {
      if (!seq.contains(i) && (_dot(i, s) - at).distance < s / 9) {
        seq.add(i);
        HapticFeedback.selectionClick();
      }
    }
    setState(() {});
  }

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    return LayoutBuilder(
      builder: (_, c) {
        final s = min(c.maxWidth, 300.0);
        return GestureDetector(
          onPanStart: (d) {
            seq.clear();
            _hit(d.localPosition, s);
          },
          onPanUpdate: (d) => _hit(d.localPosition, s),
          onPanEnd: (_) {
            setState(() => finger = null);
            if (seq.isNotEmpty) widget.onDone(seq.join('-'));
          },
          child: CustomPaint(
            size: Size.square(s),
            painter: _PatternPainter(List.of(seq), finger, s, p.primary, p.muted, _dot),
          ),
        );
      },
    );
  }
}

class _PatternPainter extends CustomPainter {
  _PatternPainter(this.seq, this.finger, this.s, this.on, this.off, this.dot);
  final List<int> seq;
  final Offset? finger;
  final double s;
  final Color on, off;
  final Offset Function(int, double) dot;

  @override
  void paint(Canvas canvas, Size size) {
    final line = Paint()
      ..color = on.withValues(alpha: 0.7)
      ..strokeWidth = 3
      ..strokeCap = StrokeCap.round;
    for (var i = 1; i < seq.length; i++) {
      canvas.drawLine(dot(seq[i - 1], s), dot(seq[i], s), line);
    }
    if (finger != null && seq.isNotEmpty) canvas.drawLine(dot(seq.last, s), finger!, line);
    for (var i = 0; i < 9; i++) {
      final hit = seq.contains(i);
      canvas.drawCircle(dot(i, s), hit ? 9 : 6, Paint()..color = hit ? on : off);
      if (hit) {
        canvas.drawCircle(
          dot(i, s),
          20,
          Paint()
            ..color = on.withValues(alpha: 0.4)
            ..style = PaintingStyle.stroke
            ..strokeWidth = 1.5,
        );
      }
    }
  }

  @override
  bool shouldRepaint(_PatternPainter o) => o.seq.length != seq.length || o.finger != finger;
}

// ---------------------------------------------------------------- the vault

/// Hidden apps. Tap to open, [show] to unhide.
class VaultPage extends StatefulWidget {
  const VaultPage({super.key});
  @override
  State<VaultPage> createState() => _VaultPageState();
}

class _VaultPageState extends State<VaultPage> {
  List<App> apps = [];
  List<String> hidden = [];

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    final a = await Native.apps();
    final h = await Store.hidden();
    if (mounted) {
      setState(() {
        apps = a.where((x) => h.contains(x.pkg)).toList();
        hidden = h;
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    return Scaffold(
      backgroundColor: p.bg,
      body: ListView(
        padding: EdgeInsets.fromLTRB(18, safeTop(context) + 24, 18, MediaQuery.paddingOf(context).bottom + 24),
        children: [
          Row(
            children: [
              Text('隠', style: R.jp(28, color: p.primary)),
              const SizedBox(width: 12),
              Text('VAULT · ${apps.length}', style: R.eyebrow(p.fg, 1.3)),
            ],
          ),
          const SizedBox(height: 20),
          if (apps.isEmpty) Text('nothing hidden · long-press an app → hide', style: R.mono(12, color: p.muted)),
          for (final a in apps)
            InkWell(
              onTap: () {
                Native.launch(a.pkg);
                Navigator.pop(context);
              },
              child: Padding(
                padding: const EdgeInsets.symmetric(vertical: 10),
                child: Row(
                  children: [
                    Tinted(icon: a.icon, size: 36),
                    const SizedBox(width: 14),
                    Expanded(
                      child: Text(a.label, style: R.mono(14, color: p.fg)),
                    ),
                    GestureDetector(
                      behavior: HitTestBehavior.opaque,
                      onTap: () async {
                        hidden.remove(a.pkg);
                        await Store.setHidden(hidden);
                        _load();
                      },
                      child: Padding(
                        padding: const EdgeInsets.all(8),
                        child: Text(
                          '[show]',
                          style: R.mono(11, color: p.primary, w: FontWeight.w700),
                        ),
                      ),
                    ),
                  ],
                ),
              ),
            ),
        ],
      ),
    );
  }
}
