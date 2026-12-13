import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'crop.dart';
import 'lock.dart';
import 'native.dart';
import 'settings.dart';
import 'theme.dart';
import 'vault.dart';
import 'walls.dart';
import 'widgets.dart';

/// 設定 — every knob, live. Long-press the home screen to get here.
class SettingsPage extends StatefulWidget {
  const SettingsPage({super.key});
  @override
  State<SettingsPage> createState() => _SettingsPageState();
}

class _SettingsPageState extends State<SettingsPage> {
  bool busy = false;
  String? page; // null = the index

  static const _pages = [
    ('look', '壁', 'look', 'wallpaper, colours, text size'),
    ('clock', '時', 'clock', 'style, size, position'),
    ('bar', '帯', 'status bar', 'what the top bar shows, bar in every app'),
    ('home', '殻', 'home', 'dock, icons, seal'),
    ('lock', '錠', 'lockscreen', 'ryoku lock, widgets, depth'),
    ('vault', '隠', 'vault', 'hidden apps, secret, gestures'),
  ];
  String? status; // shown under the title while depth/colour work runs
  List<App> apps = [];
  List<String> hidden = [];

  @override
  void initState() {
    super.initState();
    Native.apps().then((a) async {
      final h = await Store.hidden();
      if (!mounted) return;
      setState(() {
        apps = a;
        hidden = h;
      });
    });
  }

  Cfg get c => Store.cfg.value;
  void put(Cfg n, {bool recolor = false}) async {
    if (recolor) setState(() => busy = true);
    await Store.set(n, recolor: recolor);
    if (mounted) setState(() => busy = false);
  }

  Future<void> _pickWall() async {
    final path = await Native.pickImage('wall');
    if (path == null) return;
    PaintingBinding.instance.imageCache.clear();
    await Store.setWall(c.copy(wall: path, subject: null, subjectRows: const []));
    _cut();
  }

  /// Cut the subject out of the current wallpaper on device.
  Future<void> _cut() async {
    final wall = c.wall;
    if (wall == null) return;
    setState(() {
      busy = true;
      status = 'cutting subject…';
    });
    try {
      final (subject, rows) = await Native.cutDepth(wall);
      PaintingBinding.instance.imageCache.clear();
      await Store.set(c.copy(subject: subject, subjectRows: rows, depth: true));
      status = null;
    } catch (e) {
      status = '$e';
    }
    if (mounted) setState(() => busy = false);
  }

  Future<void> _pickSubject() async {
    final path = await Native.pickImage('subject');
    if (path == null) return;
    PaintingBinding.instance.imageCache.clear();
    put(c.copy(subject: path, subjectRows: const [], depth: true));
  }

  Future<void> _toggleLock(bool on) async {
    if (on && !await Native.overlayOk()) {
      await Native.requestOverlay(); // needed to raise the lock from a screen-off broadcast
      return;
    }
    put(c.copy(lock: on));
    await Future.delayed(const Duration(milliseconds: 50)); // let prefs land before native reads them
    await Native.setLock(on);
  }

  @override
  Widget build(BuildContext context) {
    final pad = MediaQuery.paddingOf(context);
    return ValueListenableBuilder(
      valueListenable: Store.cfg,
      builder: (context, c, _) {
        final p = c.pal;
        return PopScope(
          canPop: page == null,
          onPopInvokedWithResult: (did, _) {
            if (!did) setState(() => page = null);
          },
          child: Scaffold(
            backgroundColor: p.bg,
            body: ListView(
              padding: EdgeInsets.fromLTRB(16, safeTop(context) + 12, 16, pad.bottom + 30),
              children: [
                Row(
                  children: [
                    GestureDetector(
                      onTap: page == null ? null : () => setState(() => page = null),
                      child: Text(page == null ? '設定' : '←', style: R.jp(28, color: p.primary)),
                    ),
                    const SizedBox(width: 12),
                    Text(
                      page == null ? 'RYOKU · SETTINGS' : _pages.firstWhere((x) => x.$1 == page).$3.toUpperCase(),
                      style: R.eyebrow(p.muted, 1.2),
                    ),
                    const Spacer(),
                    if (busy)
                      SizedBox.square(
                        dimension: 14,
                        child: CircularProgressIndicator(strokeWidth: 1.5, color: p.primary),
                      ),
                  ],
                ),
                if (status != null)
                  Padding(
                    padding: const EdgeInsets.only(top: 8),
                    child: Text(status!, style: R.mono(11, color: p.primary)),
                  ),
                const SizedBox(height: 22),

                if (page == null) ...[
                  for (final (id, glyph, title, sub) in _pages)
                    _action(title, sub, glyph, () => setState(() => page = id)),
                ],
                if (page == 'look')
                  _section('text', [
                    _slider(
                      'text size',
                      c.textScale,
                      0.75,
                      1.15,
                      (v) => put(c.copy(textScale: v)),
                      label: '${(c.textScale * 100).round()}%',
                    ),
                  ]),
                if (page == 'bar')
                  _section('status bar', [
                    _toggle('weekday', 'SUN next to the time', c.barDay, (v) => put(c.copy(barDay: v))),
                    _toggle('network', 'signal bars, 4G/5G, VoLTE, wifi', c.barNet, (v) => put(c.copy(barNet: v))),
                    _toggle('battery number', 'percentage next to the glyph', c.barPct, (v) => put(c.copy(barPct: v))),
                    _toggle(
                      'solid strip',
                      'home bar on a solid band instead of a fade',
                      c.barSolid,
                      (v) => put(c.copy(barSolid: v)),
                    ),
                    _action(
                      'ryoku bar everywhere',
                      'replace the stock bar + shade in every app · accessibility → Ryoku bar',
                      '帯',
                      Native.barSettings,
                    ),
                  ]),
                if (page == 'look')
                  _section('wallpaper', [
                    _action('wallpapers', 'your collection + wallhaven search', '壁', () {
                      Navigator.of(context).push(MaterialPageRoute(builder: (_) => const WallsPage()));
                    }),
                    _action('crop & position', 'drag and pinch to frame it', '切', () {
                      Navigator.of(context).push(MaterialPageRoute(builder: (_) => const CropPage()));
                    }),
                    _action('from file', c.bundled ? 'ryoku default' : 'pick any image', '選', _pickWall),
                    if (!c.bundled)
                      _action(
                        'auto cutout',
                        c.subject != null ? 'subject cut · tap to redo' : 'cut the subject out',
                        '切',
                        _cut,
                      ),
                    _action('cutout from file', 'use your own png (ryoku stage)', '層', _pickSubject),
                    if (!c.bundled)
                      _action(
                        'reset',
                        'back to ryoku wall',
                        '戻',
                        () => Store.setWall(c.copy(wall: null, subject: null, subjectRows: const [])),
                      ),
                    _toggle('depth effect', 'clock between wall and subject', c.depth, (v) => put(c.copy(depth: v))),
                    _slider('parallax', c.parallax, 0, 1, (v) {
                      put(c.copy(parallax: v));
                      v > 0 ? Parallax.start() : Parallax.stop();
                    }, label: c.parallax == 0 ? 'off · sensor idle' : '${(c.parallax * 100).round()}%'),
                  ]),

                if (page == 'look')
                  _section('color', [
                    _segments<ColorMode>(
                      ColorMode.values,
                      c.colorMode,
                      (m) => put(c.copy(colorMode: m), recolor: true),
                    ),
                    const SizedBox(height: 10),
                    if (c.colorMode == ColorMode.custom)
                      Wrap(
                        spacing: 8,
                        runSpacing: 8,
                        children: [
                          for (final s in const [
                            0xFFFFB782,
                            0xFFE34234,
                            0xFFE6C277,
                            0xFF7FB8A4,
                            0xFF8AA4FF,
                            0xFFC49BFF,
                            0xFFFF8FB1,
                            0xFFB0B0B0,
                          ])
                            GestureDetector(
                              onTap: () => put(c.copy(seed: s), recolor: true),
                              child: Container(
                                width: 30,
                                height: 30,
                                decoration: BoxDecoration(
                                  color: Color(s),
                                  borderRadius: BorderRadius.circular(R.radius - 2),
                                  border: Border.all(color: c.seed == s ? p.fg : Colors.transparent, width: 1.5),
                                ),
                              ),
                            ),
                        ],
                      ),
                    const SizedBox(height: 10),
                    Row(
                      children: [
                        for (final col in [p.bg, p.fg, p.primary, p.gold, p.muted, p.urgent])
                          Expanded(
                            child: Container(height: 16, margin: const EdgeInsets.only(right: 3), color: col),
                          ),
                      ],
                    ),
                  ]),

                if (page == 'clock')
                  _section('clock', [
                    _segments<ClockStyle>(ClockStyle.values, c.clockStyle, (s) => put(c.copy(clockStyle: s))),
                    _slider(
                      'size',
                      c.clockScale,
                      0.6,
                      1.4,
                      (v) => put(c.copy(clockScale: v)),
                      label: '${(c.clockScale * 100).round()}%',
                    ),
                    _slider(
                      'height',
                      c.clockY,
                      0.04,
                      0.6,
                      (v) => put(c.copy(clockY: v)),
                      label: '${(c.clockY * 100).round()}%',
                    ),
                  ]),

                if (page == 'home')
                  _section('shell', [
                    _toggle(
                      'double tap to lock',
                      'on empty home space · needs the Ryoku bar service',
                      c.tapLock,
                      (v) => put(c.copy(tapLock: v)),
                    ),
                    _text('seal glyph', c.mark, (v) => put(c.copy(mark: v.isEmpty ? '力' : v.characters.first))),
                    _slider(
                      'icon tint',
                      c.iconTint,
                      0,
                      1,
                      (v) => put(c.copy(iconTint: v)),
                      label: c.iconTint == 0 ? 'original' : '${(c.iconTint * 100).round()}%',
                    ),
                    _toggle(
                      'dock labels',
                      'show names under pinned apps',
                      c.dockLabels,
                      (v) => put(c.copy(dockLabels: v)),
                    ),
                  ]),

                if (page == 'vault')
                  ValueListenableBuilder(
                    valueListenable: Vault.cfg,
                    builder: (context, v, _) => _section('vault · hidden apps', [
                      if (!v.armed)
                        _action(
                          'set a secret',
                          'pin, password or pattern · guards hidden apps',
                          '鍵',
                          () => setupSecret(context),
                        )
                      else ...[
                        _action('open vault', '${hidden.length} hidden · needs your ${v.kind.name}', '隠', () async {
                          if (await askSecret(context) && context.mounted) {
                            await Navigator.of(context).push(MaterialPageRoute(builder: (_) => const VaultPage()));
                            final h = await Store.hidden();
                            if (mounted) setState(() => hidden = h);
                          }
                        }),
                        _action('change secret', 'current: ${v.kind.name}', '鍵', () => setupSecret(context)),
                        const SizedBox(height: 8),
                        Text('OPEN FROM HOME WITH', style: R.eyebrow(p.muted)),
                        const SizedBox(height: 4),
                        for (final MapEntry(key: id, value: name) in Vault.gestureNames.entries)
                          _toggle(name, 'on the home screen', v.gestures.contains(id), (on) {
                            Vault.save(v.copy(gestures: on ? {...v.gestures, id} : ({...v.gestures}..remove(id))));
                          }),
                      ],
                    ]),
                  ),

                if (page == 'lock')
                  _section('lockscreen', [
                    _action('edit lockscreen', 'clock, widgets and layout, live', '錠', () {
                      Navigator.of(context).push(MaterialPageRoute(builder: (_) => const LockScreen(editing: true)));
                    }),
                    _toggle(
                      'ryoku lock',
                      'shown over the system keyguard; your PIN still applies',
                      c.lock,
                      _toggleLock,
                    ),
                    if (c.lock) ...[
                      _segments<ClockStyle>(ClockStyle.values, c.lockClockStyle, (s) => put(c.copy(lockClockStyle: s))),
                      _toggle('depth clock', 'clock behind the subject', c.lockDepth, (v) => put(c.copy(lockDepth: v))),
                      _text('custom text', c.lockText, (v) => put(c.copy(lockText: v))),
                      const SizedBox(height: 8),
                      Text('WIDGETS · DRAG TO ORDER', style: R.eyebrow(p.muted)),
                      const SizedBox(height: 6),
                      _lockWidgetList(c),
                      _action('preview', 'show the lock now', '見', Native.previewLock),
                    ],
                  ]),
              ],
            ),
          ),
        );
      },
    );
  }

  // ---------------------------------------------------------------- controls

  Widget _section(String title, List<Widget> children) => Padding(
    padding: const EdgeInsets.only(bottom: 18),
    child: Panel(
      padding: const EdgeInsets.fromLTRB(14, 14, 14, 10),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [Eyebrow(title), const SizedBox(height: 12), ...children],
      ),
    ),
  );

  Widget _rowShell(String title, String? sub, Widget trailing, {VoidCallback? onTap}) {
    final p = Pal.of(context);
    return GestureDetector(
      behavior: HitTestBehavior.opaque,
      onTap: onTap,
      child: Padding(
        padding: const EdgeInsets.symmetric(vertical: 8),
        child: Row(
          children: [
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(title, style: R.mono(13, color: p.fg)),
                  if (sub != null) Text(sub, style: R.mono(10, color: p.muted)),
                ],
              ),
            ),
            trailing,
          ],
        ),
      ),
    );
  }

  Widget _action(String title, String sub, String kanji, VoidCallback onTap) => _rowShell(
    title,
    sub,
    Text(
      kanji,
      style: R.jp(18, color: Pal.of(context).primary).copyWith(fontFamilyFallback: const ['sans-serif']),
    ),
    onTap: () {
      HapticFeedback.selectionClick();
      onTap();
    },
  );

  Widget _toggle(String title, String sub, bool v, ValueChanged<bool> on) {
    final p = Pal.of(context);
    return _rowShell(
      title,
      sub,
      AnimatedContainer(
        duration: const Duration(milliseconds: 160),
        width: 38,
        height: 20,
        padding: const EdgeInsets.all(3),
        alignment: v ? Alignment.centerRight : Alignment.centerLeft,
        decoration: BoxDecoration(
          color: p.primary.withValues(alpha: v ? R.selectedFill : 0.04),
          border: Border.all(color: v ? p.primary : p.muted.withValues(alpha: 0.4)),
          borderRadius: BorderRadius.circular(4),
        ),
        child: Container(width: 12, height: 12, color: v ? p.primary : p.muted),
      ),
      onTap: () {
        HapticFeedback.selectionClick();
        on(!v);
      },
    );
  }

  Widget _slider(String title, double v, double min, double max, ValueChanged<double> on, {required String label}) {
    final p = Pal.of(context);
    return Padding(
      padding: const EdgeInsets.only(top: 6),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Text(title, style: R.mono(13, color: p.fg)),
              const Spacer(),
              Text(
                label,
                style: R.mono(10, color: p.primary, w: FontWeight.w700, track: 1),
              ),
            ],
          ),
          SliderTheme(
            data: SliderThemeData(
              trackHeight: 1.5,
              activeTrackColor: p.primary,
              inactiveTrackColor: p.muted.withValues(alpha: 0.3),
              thumbColor: p.primary,
              overlayShape: SliderComponentShape.noOverlay,
              thumbShape: const _SquareThumb(),
            ),
            child: Slider(value: v.clamp(min, max), min: min, max: max, onChanged: on),
          ),
        ],
      ),
    );
  }

  Widget _segments<T extends Enum>(List<T> values, T current, ValueChanged<T> on) {
    final p = Pal.of(context);
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 4),
      // four per row, so long enums wrap instead of squeezing
      child: Column(
        children: [
          for (var r = 0; r < values.length; r += 4)
            Padding(
              padding: const EdgeInsets.only(bottom: 4),
              child: Row(
                children: [
                  for (final v in values.skip(r).take(4))
                    Expanded(
                      child: GestureDetector(
                        onTap: () {
                          HapticFeedback.selectionClick();
                          on(v);
                        },
                        child: Container(
                          margin: const EdgeInsets.only(right: 4),
                          padding: const EdgeInsets.symmetric(vertical: 9),
                          alignment: Alignment.center,
                          decoration: BoxDecoration(
                            color: p.primary.withValues(alpha: v == current ? R.selectedFill : 0.04),
                            border: Border.all(color: v == current ? p.primary : p.muted.withValues(alpha: 0.3)),
                            borderRadius: BorderRadius.circular(R.radius - 3),
                          ),
                          child: Text(v.name.toUpperCase(), style: R.eyebrow(v == current ? p.fg : p.muted)),
                        ),
                      ),
                    ),
                  for (var k = values.skip(r).take(4).length; k < 4; k++) const Expanded(child: SizedBox()),
                ],
              ),
            ),
        ],
      ),
    );
  }

  Widget _text(String title, String value, ValueChanged<String> on) {
    final p = Pal.of(context);
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 6),
      child: Row(
        children: [
          Text(title, style: R.mono(13, color: p.fg)),
          const SizedBox(width: 16),
          Expanded(
            child: TextFormField(
              initialValue: value,
              textAlign: TextAlign.right,
              style: R.mono(13, color: p.primary).copyWith(fontFamilyFallback: const ['Jp', 'sans-serif']),
              decoration: InputDecoration(
                isDense: true,
                border: UnderlineInputBorder(borderSide: BorderSide(color: p.muted.withValues(alpha: 0.3))),
                focusedBorder: UnderlineInputBorder(borderSide: BorderSide(color: p.primary)),
              ),
              onFieldSubmitted: on,
              onTapOutside: (_) => FocusManager.instance.primaryFocus?.unfocus(),
              onChanged: on,
            ),
          ),
        ],
      ),
    );
  }

  Widget _lockWidgetList(Cfg c) {
    final p = Pal.of(context);
    // enabled first in user order, then the disabled ones
    final order = [...c.lockWidgets, ...lockWidgetIds.where((id) => !c.lockWidgets.contains(id))];
    return ReorderableListView(
      shrinkWrap: true,
      physics: const NeverScrollableScrollPhysics(),
      buildDefaultDragHandles: false,
      proxyDecorator: (child, _, _) => Material(color: Colors.transparent, child: child),
      onReorderItem: (from, to) {
        final list = [...order]..insert(to, order.removeAt(from));
        put(c.copy(lockWidgets: list.where(c.lockWidgets.contains).toList()));
      },
      children: [
        for (var i = 0; i < order.length; i++)
          Container(
            key: ValueKey(order[i]),
            margin: const EdgeInsets.only(bottom: 4),
            padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 8),
            decoration: BoxDecoration(
              color: p.fg.withValues(alpha: 0.04),
              borderRadius: BorderRadius.circular(R.radius - 3),
            ),
            child: Row(
              children: [
                ReorderableDragStartListener(
                  index: i,
                  child: Text('⠿', style: R.mono(16, color: p.muted)),
                ),
                const SizedBox(width: 12),
                Expanded(
                  child: Text(order[i], style: R.mono(13, color: c.lockWidgets.contains(order[i]) ? p.fg : p.muted)),
                ),
                GestureDetector(
                  onTap: () {
                    final on = c.lockWidgets.contains(order[i]);
                    put(
                      c.copy(
                        lockWidgets: on
                            ? (c.lockWidgets.where((x) => x != order[i]).toList())
                            : order.where((x) => c.lockWidgets.contains(x) || x == order[i]).toList(),
                      ),
                    );
                  },
                  child: Text(
                    c.lockWidgets.contains(order[i]) ? '[on]' : '[off]',
                    style: R.mono(
                      11,
                      color: c.lockWidgets.contains(order[i]) ? p.primary : p.muted,
                      w: FontWeight.w700,
                    ),
                  ),
                ),
              ],
            ),
          ),
      ],
    );
  }
}

class _SquareThumb extends SliderComponentShape {
  const _SquareThumb();
  @override
  Size getPreferredSize(bool isEnabled, bool isDiscrete) => const Size(10, 10);
  @override
  void paint(
    PaintingContext context,
    Offset center, {
    required Animation<double> activationAnimation,
    required Animation<double> enableAnimation,
    required bool isDiscrete,
    required TextPainter labelPainter,
    required RenderBox parentBox,
    required SliderThemeData sliderTheme,
    required TextDirection textDirection,
    required double value,
    required double textScaleFactor,
    required Size sizeWithOverflow,
  }) {
    context.canvas.drawRect(
      Rect.fromCenter(center: center, width: 10, height: 10),
      Paint()..color = sliderTheme.thumbColor!,
    );
  }
}
