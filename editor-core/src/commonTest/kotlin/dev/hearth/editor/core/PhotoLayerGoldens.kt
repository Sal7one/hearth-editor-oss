package dev.hearth.editor.core

/*
 * Documents and a journal in the exact shapes the layers v1 and v2 rules wrote before layers v3,
 * produced on 29 September 2026 by an encoder that is independent of this code base (Python json,
 * zlib crc32). They must decode, re-encode and replay to identical bytes. The IDs and values are
 * synthetic QA data, not bytes pulled from a device.
 */

/** Schema-1 `project.json`: one image layer with an opacity and a visibility change. */
internal val LAYERS_V1_SCHEMA1 = """
{
    "schemaVersion": 1,
    "id": "0b5f3c9e-7d2a-4c1e-9f4b-2a6d8e1c3b70",
    "title": "red-qa",
    "kind": "PHOTO",
    "assets": [
        {
            "id": "source",
            "kind": "PHOTO",
            "relativePath": "assets/original",
            "displayName": "red-qa.png"
        },
        {
            "id": "layer-a",
            "kind": "PHOTO",
            "relativePath": "assets/layer-a",
            "displayName": "sticker.png"
        }
    ],
    "photoEdits": [
        {
            "kind": "ROTATE_90",
            "x": 0,
            "y": 0,
            "width": 0,
            "height": 0
        },
        {
            "kind": "CROP",
            "x": 0,
            "y": 56,
            "width": 600,
            "height": 488
        },
        {
            "kind": "LAYER",
            "x": 0,
            "y": 0,
            "width": 0,
            "height": 0,
            "layer": {
                "op": "ADD",
                "layer": {
                    "id": "l1",
                    "assetId": "layer-a",
                    "x": 10,
                    "y": 20,
                    "opacityPercent": 100,
                    "visible": true
                }
            }
        },
        {
            "kind": "LAYER",
            "x": 0,
            "y": 0,
            "width": 0,
            "height": 0,
            "layer": {
                "op": "OPACITY",
                "layer": {
                    "id": "l1",
                    "assetId": "layer-a",
                    "x": 10,
                    "y": 20,
                    "opacityPercent": 80,
                    "visible": true
                }
            }
        },
        {
            "kind": "LAYER",
            "x": 0,
            "y": 0,
            "width": 0,
            "height": 0,
            "layer": {
                "op": "VISIBILITY",
                "layer": {
                    "id": "l1",
                    "assetId": "layer-a",
                    "x": 10,
                    "y": 20,
                    "opacityPercent": 80,
                    "visible": false
                }
            }
        }
    ],
    "redoEdits": [],
    "tracks": []
}
""".trimIndent()

/** Schema-2 revision 9: image, text and paint layers, blend, mask, strokes, reorder, one redo. */
internal val LAYERS_V2_DOCUMENT =
    """
    {"schemaVersion":2,"revision":9,"id":"0b5f3c9e-7d2a-4c1e-9f4b-2a6d8e1c3b70","title":"red-qa","kind":"PHOTO","assets":[{"id":"source","kind":"PHOTO","relativePath":"assets/original","displayName":"red-qa.png"},{"id":"layer-a","kind":"PHOTO","relativePath":"assets/layer-a","displayName":"sticker.png"}],"photoEdits":[
    {"kind":"ROTATE_90","x":0,"y":0,"width":0,"height":0},
    {"kind":"CROP","x":0,"y":56,"width":600,"height":488},
    {"kind":"LAYER","x":0,"y":0,"width":0,"height":0,"layer":{"op":"ADD","layer":{"id":"l1","assetId":"layer-a","x":10,"y":20,"opacityPercent":100,"visible":true}}},
    {"kind":"LAYER","x":0,"y":0,"width":0,"height":0,"layer":{"op":"ADD","layer":{"id":"t1","assetId":null,"x":30,"y":40,"opacityPercent":100,"visible":true,"kind":"TEXT","text":{"text":"AlUla","sizePx":48,"argb":-1,"bold":true}}}},
    {"kind":"LAYER","x":0,"y":0,"width":0,"height":0,"layer":{"op":"ADD","layer":{"id":"p1","assetId":null,"x":0,"y":0,"opacityPercent":65,"visible":true,"kind":"PAINT","width":480,"height":600}}},
    {"kind":"LAYER","x":0,"y":0,"width":0,"height":0,"layer":{"op":"BLEND","layer":{"id":"t1","assetId":null,"x":30,"y":40,"opacityPercent":100,"visible":true,"kind":"TEXT","blend":"MULTIPLY","text":{"text":"AlUla","sizePx":48,"argb":-1,"bold":true}}}},
    {"kind":"LAYER","x":0,"y":0,"width":0,"height":0,"layer":{"op":"MASK","layer":{"id":"l1","assetId":"layer-a","x":10,"y":20,"opacityPercent":100,"visible":true,"masked":true}}},
    {"kind":"LAYER","x":0,"y":0,"width":0,"height":0,"layer":{"op":"STROKE","layer":{"id":"l1","assetId":"layer-a","x":10,"y":20,"opacityPercent":100,"visible":true,"masked":true},"stroke":{"target":"MASK","mode":"ERASE","points":[0,0],"radiusPx16":160,"hardnessPercent":100,"opacityPercent":100}}},
    {"kind":"LAYER","x":0,"y":0,"width":0,"height":0,"layer":{"op":"REORDER","layer":{"id":"p1","assetId":null,"x":0,"y":0,"opacityPercent":65,"visible":true,"kind":"PAINT","width":480,"height":600},"index":0}}],"redoEdits":[
    {"kind":"LAYER","x":0,"y":0,"width":0,"height":0,"layer":{"op":"STROKE","layer":{"id":"p1","assetId":null,"x":0,"y":0,"opacityPercent":65,"visible":true,"kind":"PAINT","width":480,"height":600},"stroke":{"target":"PAINT","mode":"PAINT","points":[160,160,800,160],"radiusPx16":64,"hardnessPercent":50,"opacityPercent":100,"rgba":-8388353}}}],"tracks":[]}
    """
        .trimIndent()
        .replace("\n", "")

/** Six journal records after [LayerFixtures.base] at revision 0: crc32, length, payload. */
internal val LAYERS_V2_JOURNAL =
    listOf(
        """1f907f24 328 {"journalVersion":1,"projectId":"0b5f3c9e-7d2a-4c1e-9f4b-2a6d8e1c3b70","baseRevision":0,"revision":1,"command":{"type":"photo.layer.add","asset":{"id":"layer-a","kind":"PHOTO","relativePath":"assets/layer-a","displayName":"sticker.png"},"layer":{"id":"l1","assetId":"layer-a","x":10,"y":20,"opacityPercent":100,"visible":true}}}""",
        """d8b746f4 295 {"journalVersion":1,"projectId":"0b5f3c9e-7d2a-4c1e-9f4b-2a6d8e1c3b70","baseRevision":1,"revision":2,"command":{"type":"photo.layer.new","layer":{"id":"t1","assetId":null,"x":30,"y":40,"opacityPercent":100,"visible":true,"kind":"TEXT","text":{"text":"AlUla","sizePx":48,"argb":-1,"bold":true}}}}""",
        """d04f0b82 168 {"journalVersion":1,"projectId":"0b5f3c9e-7d2a-4c1e-9f4b-2a6d8e1c3b70","baseRevision":2,"revision":3,"command":{"type":"photo.layer.mask","layerId":"l1","masked":true}}""",
        """785344a0 273 {"journalVersion":1,"projectId":"0b5f3c9e-7d2a-4c1e-9f4b-2a6d8e1c3b70","baseRevision":3,"revision":4,"command":{"type":"photo.layer.stroke","layerId":"l1","stroke":{"target":"MASK","mode":"ERASE","points":[0,0],"radiusPx16":160,"hardnessPercent":100,"opacityPercent":100}}}""",
        """5fcb3587 187 {"journalVersion":1,"projectId":"0b5f3c9e-7d2a-4c1e-9f4b-2a6d8e1c3b70","baseRevision":4,"revision":5,"command":{"type":"photo.layer.blend","layerId":"t1","from":"NORMAL","to":"MULTIPLY"}}""",
        """8ff5a291 133 {"journalVersion":1,"projectId":"0b5f3c9e-7d2a-4c1e-9f4b-2a6d8e1c3b70","baseRevision":5,"revision":6,"command":{"type":"photo.undo"}}""",
    )
