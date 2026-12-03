from pathlib import Path

project = Path(SPECPATH)
assets = [('qml', 'qml'), ('cover.png', '.'), ('demo.mp4', '.'), ('icon.ico', '.'), ('sources.json', '.')]

a = Analysis(
    [str(project / 'app.py')],
    datas=[(str(project / name), location) for name, location in assets],
    hiddenimports=['PIL.Image'],  # PyAV imports this lazily from its compiled video frame module.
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
