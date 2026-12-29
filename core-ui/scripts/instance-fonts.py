"""Reproduce packaged static weights: fonttools==4.60.1; no network required."""
from pathlib import Path
import hashlib
from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont

root = Path(__file__).resolve().parents[1]
rows = []
for family, weights in [('bricolage', [700]), ('readex', [400, 500, 600, 700])]:
    source = root / 'font-sources' / f'{family}_variable.ttf'
    for weight in weights:
        font = TTFont(source, recalcTimestamp=False)
        axes = {axis.axisTag: axis.defaultValue for axis in font['fvar'].axes}
        axes['wght'] = weight
        font = instantiateVariableFont(font, axes, inplace=True)
        font.recalcTimestamp = False
        font['OS/2'].usWeightClass = weight
        destination = root / 'src/commonMain/composeResources/font' / f'{family}_{weight}.ttf'
        font.save(destination)
        rows.append((str(destination.relative_to(root)), hashlib.sha256(destination.read_bytes()).hexdigest(), f'fontTools4.60.1 static instance of font-sources/{family}_variable.ttf; axes={axes}'))
manifest = root / 'font-provenance.tsv'
lines = [line for line in manifest.read_text().splitlines() if 'static instance' not in line]
manifest.write_text('\n'.join(lines) + '\n' + ''.join('\t'.join(row)+'\n' for row in rows))
