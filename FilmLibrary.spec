from importlib.util import find_spec
from pathlib import Path
import ssl
import hashlib
import sys
from PyInstaller.utils.hooks import collect_data_files, collect_dynamic_libs

project = Path(SPECPATH)
mpv_dll = project / 'build/libmpv/libmpv-2.dll'
if not mpv_dll.is_file():
    raise SystemExit('Run fetch-mpv.ps1 to provision the Windows x64 libmpv runtime.')
if hashlib.sha256(mpv_dll.read_bytes()).hexdigest() != '0cdea144d82472c0fa7b74e6184d30cbea123d2bcad9f4f8dec9bded4fccb62a':
    raise SystemExit('Unexpected libmpv build. Run fetch-mpv.ps1 again.')
ssl_spec = find_spec('_ssl')
ssl_directory = Path(ssl_spec.origin).parent if ssl_spec and ssl_spec.origin else None
ssl_binaries = [(str(dll), '.') for dll in ssl_directory.glob('lib*-3*.dll')
                if dll.name.startswith(('libssl-', 'libcrypto-'))] if (sys.platform == 'win32' and ssl_directory) else []
assets = [('qml', 'qml'), ('plugins', 'plugins'), ('cover.png', '.'), ('logo.png', '.'), ('icon.ico', '.'), ('sources.json', '.')]
# Codex's Python SSLContext loads this trust policy beside ssl.py.
trust_policy = Path(ssl.__file__).with_name('codex-rejected-cas.pem')
tls_assets = [(str(trust_policy), '.')] if trust_policy.is_file() else []

a = Analysis(
    [str(project / 'app.py')],
    binaries=[(str(mpv_dll), '.')] + ssl_binaries + collect_dynamic_libs('ctranslate2'),
    datas=[(str(project / name), location) for name, location in assets] + tls_assets + collect_data_files('faster_whisper'),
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
    name='Vesper',
    console=False,
    upx=False,
    icon=str(project / 'icon.ico'),
)
