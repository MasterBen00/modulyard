import 'dart:async';
import 'dart:convert';
import 'dart:ui' as ui;

import 'package:flutter/gestures.dart';
import 'package:flutter/material.dart' hide Page;
import 'package:flutter/services.dart';
import 'package:image_picker/image_picker.dart';
import 'package:mobile_scanner/mobile_scanner.dart';

/// Reads codes with the camera, with a scanner that types, or by hand.
class ScanBox extends StatefulWidget {
  const ScanBox({super.key, required this.onScan, this.label = 'Code'});

  /// Returns whether the code was wrong here, so the phone can shake differently.
  final bool Function(String code) onScan;
  final String label;
  @override
  State<ScanBox> createState() => _ScanBoxState();
}

class _ScanBoxState extends State<ScanBox> {
  final code = TextEditingController();
  final focus = FocusNode();
  MobileScannerController? camera;
  String before = '';
  DateTime since = DateTime(2000);

  @override
  void dispose() {
    code.dispose();
    focus.dispose();
    unawaited(camera?.dispose());
    super.dispose();
  }

  void take(String text) {
    if (text.trim().isEmpty) return;
    final bad = widget.onScan(text.trim());
    unawaited(bad ? HapticFeedback.heavyImpact() : HapticFeedback.selectionClick());
  }

  void seen(BarcodeCapture found) {
    final text = found.barcodes.firstOrNull?.rawValue;
    if (text == null) return;
    // The same label stays in view for a while. Count it again only after it was away for two seconds.
    final now = DateTime.now();
    final again = text != before || now.difference(since).inMilliseconds > 2000;
    before = text;
    since = now;
    if (again) take(text);
  }

  void typed(String text) {
    take(text);
    code.clear();
    focus.requestFocus();
  }

  void film() => setState(() {
        if (camera case final old?) {
          camera = null;
          unawaited(old.dispose());
        } else {
          camera = MobileScannerController(detectionSpeed: DetectionSpeed.normal, detectionTimeoutMs: 250);
        }
      });

  @override
  Widget build(BuildContext context) => Column(crossAxisAlignment: CrossAxisAlignment.stretch, spacing: 10, children: [
        if (camera != null)
          ClipRRect(
            borderRadius: BorderRadius.circular(10),
            child: SizedBox(
              height: 220,
              child: MobileScanner(controller: camera, onDetect: seen, errorBuilder: (context, _) => const ColoredBox(color: Colors.black87, child: Center(child: Padding(padding: EdgeInsets.all(20), child: Text('The camera is not available. Allow it in the settings of this phone, or type the code.', textAlign: TextAlign.center, style: TextStyle(color: Colors.white)))))),
            ),
          ),
        Row(spacing: 8, children: [
          Expanded(child: TextField(controller: code, focusNode: focus, autocorrect: false, enableSuggestions: false, textInputAction: TextInputAction.done, onSubmitted: typed,
              // Keeps the box open, so a quick scanner loses nothing between two codes.
              onEditingComplete: () {}, decoration: InputDecoration(labelText: widget.label))),
          IconButton.outlined(onPressed: film, tooltip: camera == null ? 'Scan with the camera' : 'Close the camera', iconSize: 26, padding: const EdgeInsets.all(14), icon: Icon(camera == null ? Icons.qr_code_scanner : Icons.close)),
        ]),
      ]);
}

/// Takes a photo that is small enough to send over a slow connection. Null when the person changed their mind.
Future<String?> takePhoto() async {
  final file = await ImagePicker().pickImage(source: ImageSource.camera, maxWidth: 1280, maxHeight: 1280, imageQuality: 70, requestFullMetadata: false);
  return file == null ? null : base64Encode(await file.readAsBytes());
}

/// A signature drawn with a finger, as a picture.
class SignaturePad extends StatefulWidget {
  const SignaturePad({super.key, required this.onChange});
  final void Function(String? png) onChange;
  @override
  State<SignaturePad> createState() => _SignaturePadState();
}

class _SignaturePadState extends State<SignaturePad> {
  final strokes = <List<Offset>>[];
  Size size = Size.zero;

  Future<void> send() async {
    final recorder = ui.PictureRecorder();
    final canvas = Canvas(recorder)..drawRect(Offset.zero & size, Paint()..color = Colors.white);
    _Ink(strokes, Colors.black).paint(canvas, size);
    final picture = recorder.endRecording();
    final image = await picture.toImage(size.width.ceil(), size.height.ceil());
    final data = await image.toByteData(format: ui.ImageByteFormat.png);
    image.dispose();
    picture.dispose();
    if (mounted && strokes.isNotEmpty) widget.onChange(base64Encode(data!.buffer.asUint8List()));
  }

  @override
  Widget build(BuildContext context) => Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
        Semantics(
          label: 'Sign here with a finger',
          child: Container(
            height: 170,
            decoration: BoxDecoration(color: Colors.white, border: Border.all(color: Theme.of(context).colorScheme.outline), borderRadius: BorderRadius.circular(8)),
            child: LayoutBuilder(builder: (context, box) {
              size = box.biggest;
              Offset inside(Offset p) => Offset(p.dx.clamp(0, size.width), p.dy.clamp(0, size.height));
              // Drawing down must not scroll the page.
              return RawGestureDetector(
                behavior: HitTestBehavior.opaque,
                gestures: {
                  _Pen: GestureRecognizerFactoryWithHandlers<_Pen>(_Pen.new, (pen) => pen
                    ..onStart = ((d) => setState(() => strokes.add([inside(d.localPosition)])))
                    ..onUpdate = ((d) => setState(() => strokes.last.add(inside(d.localPosition))))
                    ..onEnd = ((_) => unawaited(send()))),
                },
                child: CustomPaint(size: size, painter: _Ink(strokes, Colors.black)),
              );
            }),
          ),
        ),
        Align(
          alignment: Alignment.centerRight,
          child: TextButton(
              onPressed: strokes.isEmpty ? null : () {
                setState(strokes.clear);
                widget.onChange(null);
              },
              child: const Text('Clear')),
        ),
      ]);
}

class _Pen extends PanGestureRecognizer {
  @override
  void addAllowedPointer(PointerDownEvent event) {
    super.addAllowedPointer(event);
    resolve(GestureDisposition.accepted);
  }
}

class _Ink extends CustomPainter {
  _Ink(this.strokes, this.color);
  final List<List<Offset>> strokes;
  final Color color;
  @override
  void paint(Canvas canvas, Size size) {
    final pen = Paint()
      ..color = color
      ..strokeWidth = 2.6
      ..strokeCap = StrokeCap.round
      ..strokeJoin = StrokeJoin.round
      ..style = PaintingStyle.stroke;
    for (final s in strokes) {
      if (s.length == 1) {
        canvas.drawCircle(s.first, 1.6, Paint()..color = color);
      } else {
        canvas.drawPath(Path()..addPolygon(s, false), pen);
      }
    }
  }

  @override
  bool shouldRepaint(_Ink old) => true;
}
