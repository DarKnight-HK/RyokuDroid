import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'crop.dart';
import 'setup.dart';
import 'icons.dart';
import 'lock.dart';
import 'native.dart';
import 'settings.dart';
import 'theme.dart';
import 'vault.dart';
import 'walls.dart';
import 'widgets.dart';

/// 設定 — every knob, live. Long-press the home screen to get here.
class SettingsPage extends StatefulWidget {
  const SettingsPage({super.key, this.page});

  /// null = the index; otherwise one section, pushed as its own route.
  final String? page;
  @override
  State<SettingsPage> createState() => _SettingsPageState();
}

class _SettingsPageState extends State<SettingsPage> {
  bool busy = false;
  String? get page => widget.page;

  static const _pages = [
    ('look', Icons.palette_outlined, 'Wallpaper & style', 'Wallpaper, colours, depth, text size'),
    ('clock', Icons.schedule_rounded, 'Clock', 'Style, size and position'),
    ('home', Icons.home_outlined, 'Home screen', 'Dock, icons, double tap to lock'),
    ('lock', Icons.lock_outline_rounded, 'Lock screen', 'Lock, widgets, depth'),
    ('bar', Icons.space_bar_rounded, 'Status bar & control center', 'What the top bar shows, Strata bar everywhere'),
    ('vault', Icons.visibility_off_outlined, 'Hidden apps', 'Vault, secret and gestures'),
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
        final title = page == null ? 'Settings' : _pages.firstWhere((x) => x.$1 == page).$3;
        return Theme(
          data: Theme.of(context).copyWith(
            switchTheme: SwitchThemeData(
              thumbColor: WidgetStateProperty.resolveWith((st) => st.contains(WidgetState.selected) ? p.bg : p.muted),
              trackColor: WidgetStateProperty.resolveWith(
                (st) => st.contains(WidgetState.selected) ? p.primary : p.muted.withValues(alpha: 0.18),
              ),
              trackOutlineColor: WidgetStateProperty.resolveWith(
                (st) => st.contains(WidgetState.selected) ? p.primary : p.muted.withValues(alpha: 0.5),
              ),
            ),
          ),
          child: Scaffold(
            backgroundColor: p.bg,
            body: ListView(
              padding: EdgeInsets.fromLTRB(16, safeTop(context) + 8, 16, pad.bottom + 30),
              children: [
                // Android Settings layout: back arrow, then a large title
                SizedBox(
                  height: 48,
                  child: Row(
                    children: [
                      if (page != null)
                        IconButton(
                          onPressed: () => Navigator.pop(context),
                          icon: Icon(Icons.arrow_back_rounded, color: p.fg),
                        ),
                      const Spacer(),
                      if (busy)
                        Padding(
                          padding: const EdgeInsets.only(right: 12),
                          child: SizedBox.square(
                            dimension: 18,
                            child: CircularProgressIndicator(strokeWidth: 2, color: p.primary),
                          ),
                        ),
                    ],
                  ),
                ),
                Padding(
                  padding: const EdgeInsets.fromLTRB(8, 36, 8, 28),
                  child: Text(title, style: _sans(page == null ? 40 : 34, p.fg, w: FontWeight.w400)),
                ),
                if (status != null)
                  Padding(
                    padding: const EdgeInsets.fromLTRB(8, 0, 8, 12),
                    child: Text(status!, style: _sans(14, p.primary)),
                  ),

                if (page == null) _themes(c, p),
                if (page == null)
                  _card([
                    for (final (id, icon, title, sub) in _pages)
                      _row(
                        title,
                        sub,
                        leading: icon,
                        onTap: () => Navigator.of(context).push(
                          MaterialPageRoute(builder: (_) => SettingsPage(page: id)),
                        ),
                      ),
                    _row(
                      'App drawer',
                      'List or grid, tabs, frequent apps, A–Z',
                      leading: Icons.grid_view_rounded,
                      onTap: () => drawerSheet(context),
                    ),
                    _row(
                      'Icons',
                      'Shape, colour, style and size',
                      leading: Icons.apps_rounded,
                      onTap: () => iconsSheet(context, apps),
                    ),
                    _row(
                      'Permissions & setup',
                      'Home, notifications, status bar, lock and more',
                      leading: Icons.verified_user_outlined,
                      onTap: () => Navigator.of(context).push(MaterialPageRoute(builder: (_) => const SetupPage())),
                    ),
                  ]),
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
                      'Strata bar everywhere',
                      'replace the stock bar + shade in every app · accessibility → Strata bar',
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
                    _action('from file', c.bundled ? 'default wallpaper' : 'pick any image', '選', _pickWall),
                    if (!c.bundled)
                      _action(
                        'auto cutout',
                        c.subject != null ? 'subject cut · tap to redo' : 'cut the subject out',
                        '切',
                        _cut,
                      ),
                    _action('cutout from file', 'use your own PNG', '層', _pickSubject),
                    if (!c.bundled)
                      _action(
                        'reset',
                        'back to the default wallpaper',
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

                if (page == 'clock') ...[
                  // live preview on the real wallpaper colours, like the stock clock picker
                  Container(
                    height: 220,
                    margin: const EdgeInsets.only(bottom: 20),
                    clipBehavior: Clip.antiAlias,
                    alignment: Alignment.center,
                    padding: const EdgeInsets.all(20),
                    decoration: BoxDecoration(
                      borderRadius: BorderRadius.circular(28),
                      color: Color.alphaBlend(p.primary.withValues(alpha: 0.10), p.bg),
                    ),
                    child: BigClock(style: c.clockStyle, scale: 0.7),
                  ),
                  _section('format', [
                    _toggle('24-hour time', c.hour24 ? 'Shown as 13:00' : 'Shown as 1:00 PM', c.hour24, (v) => put(c.copy(hour24: v))),
                    _segments<DateFmt>(DateFmt.values, c.dateFmt, (f) => put(c.copy(dateFmt: f))),
                  ]),
                  _section('colour', [
                    _segments<ClockTint>(ClockTint.values, c.clockTint, (t) => put(c.copy(clockTint: t))),
                    _toggle('glow', 'soft shadow, readable on bright walls', c.clockGlow, (v) => put(c.copy(clockGlow: v))),
                  ]),
                ],
                if (page == 'clock')
                  _section('style', [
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
                  _section('icons', [
                    _action(
                      'shape, style and size',
                      'for every app · long-press an app to rename it or give it a picture',
                      '絵',
                      () => iconsSheet(context, apps),
                    ),
                  ]),
                if (page == 'home')
                  _section('shell', [
                    _toggle(
                      'double tap to lock',
                      'on empty home space · needs the Strata bar service',
                      c.tapLock,
                      (v) => put(c.copy(tapLock: v)),
                    ),
                    // the seal is the Ryoku look's mark
                    if (c.theme == UiTheme.ryoku)
                      _text('seal glyph', c.mark, (v) => put(c.copy(mark: v.isEmpty ? '力' : v.characters.first))),
                    if (c.iconStyle == IconStyle.tinted)
                      _slider(
                        'icon tint',
                        c.iconTint.clamp(0.1, 1.0),
                        0.1,
                        1,
                        (v) => put(c.copy(iconTint: v)),
                        label: '${(c.iconTint * 100).round()}%',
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
                        Text('Open from home with', style: _sans(14, p.muted)),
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
                      'Strata lock',
                      'shown over the system keyguard; your PIN still applies',
                      c.lock,
                      _toggleLock,
                    ),
                    if (c.lock) ...[
                      _segments<ClockStyle>(ClockStyle.values, c.lockClockStyle, (s) => put(c.copy(lockClockStyle: s))),
                      _toggle('depth clock', 'clock behind the subject', c.lockDepth, (v) => put(c.copy(lockDepth: v))),
                      _text('custom text', c.lockText, (v) => put(c.copy(lockText: v))),
                      const SizedBox(height: 8),
                      Text('Widgets · drag to reorder', style: _sans(14, p.muted)),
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

  TextStyle _sans(double size, Color color, {FontWeight w = FontWeight.w400}) => R.sans(size, color, w: w);

  /// One tap themes: a small preview of each, the current one outlined.
  Widget _themes(Cfg c, Pal p) {
    Widget card(UiTheme t) {
      final look = Look.of(t);
      final on = c.theme == t;
      // each preview in that theme's own clock face and colours
      final (bg, ink, time) = switch (t) {
        UiTheme.strata => (
          [p.primary.withValues(alpha: 0.55), p.bg],
          Colors.white.withValues(alpha: 0.9),
          const TextStyle(fontFamily: 'Tall', fontSize: 34, fontWeight: FontWeight.w300, height: 1),
        ),
        UiTheme.ryoku => (
          [p.bg, Color.alphaBlend(p.primary.withValues(alpha: 0.18), p.bg)],
          p.primary,
          const TextStyle(fontFamily: 'Mono', fontSize: 22, fontWeight: FontWeight.w700, height: 1),
        ),
        UiTheme.mono => (
          [const Color(0xFF2A2A2A), const Color(0xFF0E0E0E)],
          const Color(0xFFEDEDED),
          const TextStyle(fontFamily: 'sans-serif', fontSize: 24, fontWeight: FontWeight.w200, height: 1),
        ),
        UiTheme.pop => (
          [p.primary, p.gold],
          p.bg,
          const TextStyle(fontFamily: 'Bubble', fontSize: 26, height: 1),
        ),
      };
      return Expanded(
        child: GestureDetector(
          onTap: () {
            if (on) return;
            HapticFeedback.mediumImpact();
            put(c.withTheme(t), recolor: true);
          },
          child: Column(
            children: [
              AnimatedContainer(
                duration: const Duration(milliseconds: 180),
                height: 112,
                margin: const EdgeInsets.symmetric(horizontal: 4),
                decoration: BoxDecoration(
                  gradient: LinearGradient(begin: Alignment.topCenter, end: Alignment.bottomCenter, colors: bg),
                  borderRadius: BorderRadius.circular(18),
                  border: Border.all(color: on ? p.primary : p.fg.withValues(alpha: 0.12), width: on ? 2.5 : 1),
                ),
                alignment: Alignment.center,
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    if (look.kanji) Text('力', style: R.jp(12, color: ink)),
                    if (look.kanji) const SizedBox(height: 6),
                    Text('9:41', style: time.copyWith(color: ink)),
                    const SizedBox(height: 8),
                    Text(
                      look.mono ? 'Aa 01' : 'Aa',
                      style: TextStyle(
                        fontFamily: look.mono ? 'Mono' : 'sans-serif',
                        fontSize: 11,
                        color: ink.withValues(alpha: 0.75),
                      ),
                    ),
                  ],
                ),
              ),
              const SizedBox(height: 8),
              Text(look.name, style: _sans(14, on ? p.primary : p.fg, w: on ? FontWeight.w600 : FontWeight.w400)),
            ],
          ),
        ),
      );
    }

    return Padding(
      padding: const EdgeInsets.only(bottom: 22),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(8, 0, 8, 12),
            child: Text('Theme', style: _sans(15, p.primary, w: FontWeight.w600)),
          ),
          Row(children: [for (final t in UiTheme.values) card(t)]),
        ],
      ),
    );
  }

  /// Rounded group, Android-Settings style: rows separated by thin gaps.
  Widget _card(List<Widget> children) {
    final p = Pal.of(context);
    return Container(
      margin: const EdgeInsets.only(bottom: 20),
      clipBehavior: Clip.antiAlias,
      decoration: BoxDecoration(
        color: Color.alphaBlend(p.fg.withValues(alpha: 0.05), p.bg),
        borderRadius: BorderRadius.circular(24),
      ),
      child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: children),
    );
  }

  Widget _section(String title, List<Widget> children) {
    final p = Pal.of(context);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(20, 0, 20, 10),
          child: Text(title[0].toUpperCase() + title.substring(1), style: _sans(14, p.primary, w: FontWeight.w600)),
        ),
        _card([
          for (final c in children)
            c is SizedBox || c is Text ? Padding(padding: const EdgeInsets.symmetric(horizontal: 20), child: c) : c,
        ]),
      ],
    );
  }

  Widget _row(String title, String? sub, {IconData? leading, Widget? trailing, VoidCallback? onTap}) {
    final p = Pal.of(context);
    return InkWell(
      onTap: onTap == null
          ? null
          : () {
              HapticFeedback.selectionClick();
              onTap();
            },
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 16),
        child: Row(
          children: [
            if (leading != null) ...[
              Container(
                width: 40,
                height: 40,
                decoration: BoxDecoration(shape: BoxShape.circle, color: p.primary.withValues(alpha: 0.16)),
                child: Icon(leading, color: p.primary, size: 22),
              ),
              const SizedBox(width: 18),
            ],
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(title[0].toUpperCase() + title.substring(1), style: _sans(17, p.fg)),
                  if (sub != null && sub.isNotEmpty)
                    Padding(
                      padding: const EdgeInsets.only(top: 3),
                      child: Text(sub[0].toUpperCase() + sub.substring(1), style: _sans(14, p.muted)),
                    ),
                ],
              ),
            ),
            if (trailing != null) ...[const SizedBox(width: 16), trailing],
          ],
        ),
      ),
    );
  }

  /// The kanji stays as a quiet accent; the row reads like any settings row.
  Widget _action(String title, String sub, String kanji, VoidCallback onTap) => _row(
    title,
    sub,
    trailing: Icon(Icons.chevron_right_rounded, color: Pal.of(context).muted),
    onTap: onTap,
  );

  Widget _toggle(String title, String sub, bool v, ValueChanged<bool> on) =>
      _row(title, sub, trailing: Switch(value: v, onChanged: on), onTap: () => on(!v));

  Widget _slider(String title, double v, double min, double max, ValueChanged<double> on, {required String label}) {
    final p = Pal.of(context);
    return Padding(
      padding: const EdgeInsets.fromLTRB(20, 14, 20, 6),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Text(title[0].toUpperCase() + title.substring(1), style: _sans(17, p.fg)),
              const Spacer(),
              Text(label, style: _sans(14, p.muted)),
            ],
          ),
          SliderTheme(
            data: SliderThemeData(
              trackHeight: 14,
              activeTrackColor: p.primary,
              inactiveTrackColor: p.primary.withValues(alpha: 0.18),
              thumbColor: p.primary,
              overlayShape: SliderComponentShape.noOverlay,
              thumbShape: const RoundSliderThumbShape(enabledThumbRadius: 10),
              trackShape: const RoundedRectSliderTrackShape(),
            ),
            child: Padding(
              padding: const EdgeInsets.symmetric(vertical: 10),
              child: Slider(value: v.clamp(min, max), min: min, max: max, onChanged: on),
            ),
          ),
        ],
      ),
    );
  }

  /// Choice chips, wrapping: names read as words, not shouted codes.
  Widget _segments<T extends Enum>(List<T> values, T current, ValueChanged<T> on) {
    final p = Pal.of(context);
    return Padding(
      padding: const EdgeInsets.fromLTRB(20, 14, 20, 10),
      child: Wrap(
        spacing: 8,
        runSpacing: 8,
        children: [
          for (final v in values)
            ChoiceChip(
              label: Text(v.name[0].toUpperCase() + v.name.substring(1)),
              selected: v == current,
              showCheckmark: v == current,
              checkmarkColor: p.bg,
              labelStyle: _sans(14, v == current ? p.bg : p.fg, w: FontWeight.w500),
              selectedColor: p.primary,
              backgroundColor: Colors.transparent,
              side: BorderSide(color: v == current ? p.primary : p.muted.withValues(alpha: 0.4)),
              shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(10)),
              onSelected: (_) {
                HapticFeedback.selectionClick();
                on(v);
              },
            ),
        ],
      ),
    );
  }

  Widget _text(String title, String value, ValueChanged<String> on) {
    final p = Pal.of(context);
    return Padding(
      padding: const EdgeInsets.fromLTRB(20, 12, 20, 12),
      child: Row(
        children: [
          Text(title[0].toUpperCase() + title.substring(1), style: _sans(17, p.fg)),
          const SizedBox(width: 16),
          Expanded(
            child: TextFormField(
              initialValue: value,
              textAlign: TextAlign.right,
              style: _sans(16, p.primary).copyWith(fontFamilyFallback: const ['Jp']),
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
