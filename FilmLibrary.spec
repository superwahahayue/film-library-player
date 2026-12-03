from pathlib import Path
import ssl
import sys
from importlib.util import find_spec

project = Path(SPECPATH)
ssl_directory = Path(find_spec('_ssl').origin).parent
ssl_binaries = [(str(dll), '.') for dll in ssl_directory.glob('lib*-3*.dll')
                if dll.name.startswith(('libssl-', 'libcrypto-'))] if sys.platform == 'win32' else []
assets = [('qml', 'qml'), ('cover.png', '.'), ('icon.ico', '.'), ('sources.json', '.')]
# Codex's Python SSLContext loads this trust policy beside ssl.py.
trust_policy = Path(ssl.__file__).with_name('codex-rejected-cas.pem')
tls_assets = [(str(trust_policy), '.')] if trust_policy.is_file() else []

a = Analysis(
    [str(project / 'app.py')],
    binaries=ssl_binaries,
    datas=[(str(project / name), location) for name, location in assets] + tls_assets,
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
