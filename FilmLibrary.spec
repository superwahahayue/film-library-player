from pathlib import Path
from PyInstaller.utils.hooks import collect_data_files, collect_dynamic_libs

project = Path(SPECPATH)
assets = [('qml', 'qml'), ('cover.png', '.'), ('icon.ico', '.'), ('sources.json', '.')]

a = Analysis(
    [str(project / 'app.py')],
    binaries=collect_dynamic_libs('ctranslate2'),
    datas=[(str(project / name), location) for name, location in assets] + collect_data_files('faster_whisper'),
    hiddenimports=['PIL.Image'],  # PyAV imports this lazily from its compiled video frame module.
    excludes=['pkg_resources'],  # Only used by optional ONNX Runtime benchmark tools.
)
pyz = PYZ(a.pure)
exe = EXE(
    pyz,
    a.scripts,
    a.binaries,
    a.datas,
    [],
    name='FilmLibrary',
    console=False,
    upx=False,
    icon=str(project / 'icon.ico'),
)
