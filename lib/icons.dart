import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'faces.dart';
import 'native.dart';
import 'settings.dart';
import 'theme.dart';
import 'widgets.dart';

/// Every app icon at once: shape, colours and size, with live previews of
/// the user's own apps (Settings → Home screen → Icons, and edit mode).
Future<void> iconsSheet(BuildContext context, List<App> sample) {
  return liveSheet<void>(context, (ctx, c) {
    final p = c.pal;
    final apps = sample.take(4).toList();
    Widget preview(Cfg look) => Row(
      mainAxisAlignment: MainAxisAlignment.spaceEvenly,
      children: [
        for (final a in apps)
          ValueListenableBuilder(
            valueListenable: Store.cfg,
            builder: (_, _, _) => AppIcon(app: a, size: 46),
          ),
      ],
    );
    Widget shapeChip(IconShape s, String label) {
      final on = c.iconShape == s;
      return Expanded(
        child: GestureDetector(
          onTap: () {
            HapticFeedback.selectionClick();
            Store.set(c.copy(iconShape: s));
          },
          child: Column(
            children: [
              Container(
                height: 48,
                margin: const EdgeInsets.symmetric(horizontal: 4),
                decoration: BoxDecoration(
                  color: on ? p.primary.withValues(alpha: 0.16) : p.fg.withValues(alpha: 0.05),
                  borderRadius: BorderRadius.circular(14),
                  border: Border.all(color: on ? p.primary : Colors.transparent, width: 1.5),
                ),
                alignment: Alignment.center,
                child: Container(
                  width: 24,
                  height: 24,
                  decoration: ShapeDecoration(
                    color: on ? p.primary : p.muted,
                    shape: switch (s) {
                      IconShape.system => RoundedRectangleBorder(borderRadius: BorderRadius.circular(9)),
                      IconShape.circle => const CircleBorder(),
                      IconShape.squircle => ContinuousRectangleBorder(borderRadius: BorderRadius.circular(15)),
                      IconShape.rounded => RoundedRectangleBorder(borderRadius: BorderRadius.circular(6)),
                      IconShape.square => RoundedRectangleBorder(borderRadius: BorderRadius.circular(2)),
                    },
                  ),
                ),
              ),
              const SizedBox(height: 6),
              Text(label, style: R.sans(11.5, on ? p.fg : p.muted, w: on ? FontWeight.w600 : FontWeight.w400)),
            ],
          ),
        ),
      );
    }

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        sheetTitle('Icons', p),
        if (apps.isNotEmpty)
          Container(
            padding: const EdgeInsets.symmetric(vertical: 16),
            decoration: BoxDecoration(color: p.fg.withValues(alpha: 0.05), borderRadius: BorderRadius.circular(18)),
            child: preview(c),
          ),
        sheetLabel('Shape', p),
        Row(
          children: [
            shapeChip(IconShape.system, 'System'),
            shapeChip(IconShape.circle, 'Circle'),
            shapeChip(IconShape.squircle, 'Squircle'),
            shapeChip(IconShape.rounded, 'Rounded'),
            shapeChip(IconShape.square, 'Square'),
          ],
        ),
        sheetLabel('Style', p),
        Seg<IconStyle>(
          items: const {
            IconStyle.original: 'Original',
            IconStyle.themed: 'Themed',
            IconStyle.tinted: 'Tinted',
            IconStyle.grey: 'Grey',
          },
          value: c.iconStyle,
          onPick: (v) => Store.set(c.copy(iconStyle: v, iconTint: v == IconStyle.tinted ? 1 : c.iconTint)),
        ),
        Padding(
          padding: const EdgeInsets.only(top: 6),
          child: Text(switch (c.iconStyle) {
            IconStyle.original => 'Each app\'s own colours.',
            IconStyle.themed => 'One colour from your wallpaper, like Android\'s themed icons. Apps without a themed glyph get tinted.',
            IconStyle.tinted => 'The whole icon washed in your wallpaper\'s colour.',
            IconStyle.grey => 'Black and white.',
          }, style: R.sans(12.5, p.muted)),
        ),
        sheetLabel('Colour', p),
        // the wallpaper's own colours first, then fixed ones; picking one
        // while icons are in their own colours turns them themed
        SizedBox(
          height: 58,
          child: ListView(
            scrollDirection: Axis.horizontal,
            children: [
              for (final (k, name) in [
                ('accent', 'Wallpaper'),
                ('second', 'Second'),
                ('soft', 'Soft'),
                ('#FFFFFF', 'White'),
                ('#FF8A80', 'Coral'),
                ('#FFD27F', 'Amber'),
                ('#8DE0B5', 'Mint'),
                ('#82B1FF', 'Sky'),
                ('#C9A7FF', 'Lilac'),
              ])
                GestureDetector(
                  onTap: () {
                    HapticFeedback.selectionClick();
                    Store.set(c.copy(
                      iconColor: k,
                      iconStyle: c.iconStyle == IconStyle.original || c.iconStyle == IconStyle.grey ? IconStyle.themed : null,
                    ));
                  },
                  child: Padding(
                    padding: const EdgeInsets.only(right: 12),
                    child: Column(
                      children: [
                        Container(
                          width: 34,
                          height: 34,
                          decoration: BoxDecoration(
                            color: c.copy(iconColor: k).iconInk(p),
                            shape: BoxShape.circle,
                            border: Border.all(color: c.iconColor == k ? p.fg : Colors.transparent, width: 2.5),
                          ),
                        ),
                        const SizedBox(height: 4),
                        Text(name, style: R.sans(10.5, c.iconColor == k ? p.fg : p.muted)),
                      ],
                    ),
                  ),
                ),
            ],
          ),
        ),
        sheetLabel('Size', p),
        Slider(
          value: c.iconScale,
          min: 0.8,
          max: 1.25,
          divisions: 9,
          activeColor: p.primary,
          inactiveColor: p.primary.withValues(alpha: 0.18),
          onChanged: (v) => Store.set(c.copy(iconScale: v)),
        ),
        Padding(
          padding: const EdgeInsets.only(top: 4),
          child: Text('Long-press any app to rename it or give it a picture of your own.', style: R.sans(12.5, p.muted)),
        ),
        const SizedBox(height: 16),
        FilledButton(
          style: FilledButton.styleFrom(
            backgroundColor: p.primary,
            foregroundColor: p.bg,
            padding: const EdgeInsets.symmetric(vertical: 14),
            shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(16)),
          ),
          onPressed: () => Navigator.of(ctx).maybePop(),
          child: Text('Done', style: R.sans(16, p.bg, w: FontWeight.w600)),
        ),
      ],
    );
  });
}

/// One app's icon: a new name, a picture of the user's own, or back to the app's.
Future<void> editIcon(BuildContext context, App a, VoidCallback changed) {
  final name = TextEditingController(text: a.label);
  return liveSheet<void>(context, (ctx, c) {
    final p = c.pal;
    final own = c.iconImage(a.pkg) != null, renamed = c.iconLabel(a.pkg) != null;
    void rename(String v) {
      final t = v.trim();
      Store.set(c.withIconOverride(a.pkg, 'label', t.isEmpty || t == a.sysLabel ? null : t));
      changed();
    }

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        sheetTitle('Edit icon', p),
        Center(child: AppIcon(app: a, size: 72)),
        const SizedBox(height: 18),
        TextField(
          controller: name,
          textAlign: TextAlign.center,
          style: R.sans(17, p.fg, w: FontWeight.w500),
          cursorColor: p.primary,
          decoration: InputDecoration(
            isDense: true,
            hintText: a.sysLabel,
            hintStyle: R.sans(17, p.muted),
            filled: true,
            fillColor: p.fg.withValues(alpha: 0.06),
            border: OutlineInputBorder(borderRadius: BorderRadius.circular(14), borderSide: BorderSide.none),
          ),
          textInputAction: TextInputAction.done,
          onSubmitted: rename,
          onTapOutside: (_) {
            FocusManager.instance.primaryFocus?.unfocus();
            if (name.text.trim() != a.label) rename(name.text);
          },
        ),
        const SizedBox(height: 10),
        sheetRow(p, Icons.photo_library_outlined, own ? 'Choose another picture' : 'Use a picture', () async {
          final path = await Native.pickImage('icon.${a.pkg}');
          if (path == null) return;
          PaintingBinding.instance.imageCache.clear();
          await Store.set(Store.cfg.value.withIconOverride(a.pkg, 'image', path));
          changed();
        }),
        if (own || renamed)
          sheetRow(p, Icons.restart_alt_rounded, 'Back to the app\'s own icon and name', () {
            var n = Store.cfg.value.withIconOverride(a.pkg, 'image', null).withIconOverride(a.pkg, 'label', null);
            name.text = a.sysLabel;
            Store.set(n);
            changed();
          }),
        const SizedBox(height: 16),
        FilledButton(
          style: FilledButton.styleFrom(
            backgroundColor: p.primary,
            foregroundColor: p.bg,
            padding: const EdgeInsets.symmetric(vertical: 14),
            shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(16)),
          ),
          onPressed: () => Navigator.of(ctx).maybePop(),
          child: Text('Done', style: R.sans(16, p.bg, w: FontWeight.w600)),
        ),
      ],
    );
  });
}

/// How the app drawer is laid out (Settings → App drawer).
Future<void> drawerSheet(BuildContext context) {
  return liveSheet<void>(context, (ctx, c) {
    final p = c.pal;
    Widget toggle(String title, String sub, bool v, ValueChanged<bool> on) => InkWell(
      borderRadius: BorderRadius.circular(14),
      onTap: () => on(!v),
      child: Padding(
        padding: const EdgeInsets.symmetric(vertical: 10, horizontal: 4),
        child: Row(
          children: [
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(title, style: R.sans(15.5, p.fg)),
                  Text(sub, style: R.sans(12.5, p.muted)),
                ],
              ),
            ),
            Switch(
              value: v,
              onChanged: on,
              activeThumbColor: p.bg,
              activeTrackColor: p.primary,
            ),
          ],
        ),
      ),
    );
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        sheetTitle('App drawer', p),
        sheetLabel('Layout', p),
        Seg<int>(
          items: const {0: 'List', 4: 'Grid · 4', 5: 'Grid · 5'},
          value: c.drawerGrid ? c.drawerColumns : 0,
          onPick: (v) => Store.set(v == 0 ? c.copy(drawerGrid: false) : c.copy(drawerGrid: true, drawerColumns: v)),
        ),
        const SizedBox(height: 8),
        if (c.drawerGrid) toggle('Names', 'Under each icon in the grid', c.drawerLabels, (v) => Store.set(c.copy(drawerLabels: v))),
        toggle('Category tabs', 'Social, Media, Games… along the top', c.drawerTabs, (v) => Store.set(c.copy(drawerTabs: v))),
        toggle('Frequent apps', 'The apps you open most, first', c.drawerFrequent, (v) => Store.set(c.copy(drawerFrequent: v))),
        toggle('A–Z strip', 'Slide along it to jump to a letter', c.drawerLetters, (v) => Store.set(c.copy(drawerLetters: v))),
        const SizedBox(height: 12),
        FilledButton(
          style: FilledButton.styleFrom(
            backgroundColor: p.primary,
            foregroundColor: p.bg,
            padding: const EdgeInsets.symmetric(vertical: 14),
            shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(16)),
          ),
          onPressed: () => Navigator.of(ctx).maybePop(),
          child: Text('Done', style: R.sans(16, p.bg, w: FontWeight.w600)),
        ),
      ],
    );
  });
}
