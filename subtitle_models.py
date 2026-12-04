"""Local, versioned model files and the CPU/CUDA inference backends."""

from dataclasses import dataclass
import hashlib
from http.client import HTTPException
import json
import os
from pathlib import Path
import sys
from threading import Lock
from urllib.request import Request, getproxies, urlopen


@dataclass(frozen=True)
class ModelFile:
    name: str
    size: int
    sha256: str = ''


PACKS = {
    'whisper-small': (
        'Systran/faster-whisper-small', '536b0662742c02347bc0e980a01041f333bce120', (
            ModelFile('config.json', 2370),
            ModelFile('tokenizer.json', 2203239),
            ModelFile('vocabulary.txt', 459861),
            ModelFile('model.bin', 483546902, '3e305921506d8872816023e4c273e75d2419fb89b24da97b4fe7bce14170d671'),
        ),
    ),
    'm2m100-418m': (
        'mydubber-org/m2m100-418M-ct2-int8', '71ff251591f41fa743595db5577a144460d77296', (
            ModelFile('LICENSE', 1086),
            ModelFile('config.json', 233),
            ModelFile('sentencepiece.bpe.model', 2423393, 'd8f7c76ed2a5e0822be39f0a4f95a55eb19c78f4593ce609e2edbc2aea4d380a'),
            ModelFile('shared_vocabulary.json', 2924622),
            ModelFile('model.bin', 490667752, '590e9c7e229e84de8affe7b15487660a286d3d76e44a4ca10e33099b198d9a76'),
        ),
    ),
}


class Cancelled(Exception):
    pass


class SubtitleError(Exception):
    pass


def check_cancel(stopped):
    if stopped.is_set():
        raise Cancelled()


def has_file(path, size):
    try:
        return path.stat().st_size == size and path.is_file()
    except OSError:
        return False


def models_ready(root):
    return all(has_file(root / folder / file.name, file.size) for folder, (_, _, files) in PACKS.items() for file in files)


DIRECT_CHINESE = frozenset({'zh', 'yue'})
LANGUAGE_ALIASES = {'jw': 'jv', 'nn': 'no'}
HF_OFFICIAL_ENDPOINT = 'https://huggingface.co'
HF_MIRROR_ENDPOINT = 'https://hf-mirror.com'


def _has_system_proxy():
    proxies = getproxies()
    return any(str(proxies.get(key) or '').strip() for key in ('https', 'http', 'all'))


def model_download_endpoints():
    endpoint = os.environ.get('HF_ENDPOINT', '').strip().rstrip('/')
    if endpoint.startswith(('https://', 'http://')) and not any(c.isspace() for c in endpoint):
        return (endpoint,)
    if _has_system_proxy():
        return (HF_OFFICIAL_ENDPOINT, HF_MIRROR_ENDPOINT)
    return (HF_MIRROR_ENDPOINT, HF_OFFICIAL_ENDPOINT)


def model_download_url(repository, revision, filename, endpoint=None):
    base = (endpoint or model_download_endpoints()[0]).strip().rstrip('/')
    return f'{base}/{repository}/resolve/{revision}/{filename}'


def install_models(root, stopped, progress):
    total = sum(file.size for _, _, files in PACKS.values() for file in files)
    done = 0
    endpoints = list(model_download_endpoints())
    for folder, (repository, revision, files) in PACKS.items():
        destination = root / folder
        destination.mkdir(parents=True, exist_ok=True)
        for file in files:
            check_cancel(stopped)
            path = destination / file.name
            if not has_file(path, file.size):
                used = download_from_endpoints(
                    endpoints, repository, revision, path, file, stopped,
                    lambda received: progress((done + received) / total),
                )
                if used != endpoints[0]:
                    endpoints.remove(used)
                    endpoints.insert(0, used)
            done += file.size
            progress(done / total)


def download_from_endpoints(endpoints, repository, revision, path, file, stopped, progress):
    last_error = None
    for index, endpoint in enumerate(endpoints):
        url = model_download_url(repository, revision, file.name, endpoint=endpoint)
        attempts = 2 if index < len(endpoints) - 1 else 3
        try:
            download_file(url, path, file, stopped, progress, attempts=attempts)
            return endpoint
        except SubtitleError as error:
            last_error = error
    raise last_error or SubtitleError('模型下载失败。检查网络或模型目录的写入权限后重试。')


def download_file(url, path, file, stopped, progress, attempts=3):
    temporary = path.with_suffix(path.suffix + '.part')
    for attempt in range(attempts):
        check_cancel(stopped)
        offset = temporary.stat().st_size if temporary.is_file() else 0
        if offset >= file.size:
            temporary.unlink(missing_ok=True)
            offset = 0
        headers = {'User-Agent': 'FilmLibrary/1.1'}
        if offset:
            headers['Range'] = f'bytes={offset}-'
        try:
            with urlopen(Request(url, headers=headers), timeout=18) as response:
                append = offset and response.status == 206
                if append and not response.headers.get('Content-Range', '').startswith(f'bytes {offset}-'):
                    temporary.unlink(missing_ok=True)
                    raise OSError('下载服务返回了错误的文件范围。')
                received = offset if append else 0
                with temporary.open('ab' if append else 'wb') as target:
                    while chunk := response.read(1 << 18):
                        check_cancel(stopped)
                        received += len(chunk)
                        if received > file.size:
                            raise OSError('模型文件大小与清单不符。')
                        target.write(chunk)
                        progress(received)
            if received != file.size:
                raise OSError('模型下载未完成。')
            if file.sha256:
                checksum = hashlib.sha256()
                with temporary.open('rb') as source:
                    while chunk := source.read(1 << 20):
                        check_cancel(stopped)
                        checksum.update(chunk)
                if checksum.hexdigest() != file.sha256:
                    temporary.unlink(missing_ok=True)
                    raise OSError('模型文件校验失败。')
            temporary.replace(path)
            return
        except (OSError, HTTPException) as error:
            if attempt == attempts - 1:
                raise SubtitleError('模型下载失败。检查网络或模型目录的写入权限后重试。') from error
            stopped.wait(.5 * (attempt + 1))


def cuda_paths():
    base = Path(sys.executable).parent if getattr(sys, 'frozen', False) else Path(__file__).resolve().parent
    paths = [base / 'cuda']
    for variable in ('CUDA_PATH', 'CUDNN_PATH'):
        if path := os.environ.get(variable):
            directory = Path(path)
            paths.extend((directory, directory / 'bin'))
            paths.extend(sorted((directory / 'bin').glob('12.*'), reverse=True))
    nvidia = Path(os.environ.get('ProgramFiles', 'C:/Program Files')) / 'NVIDIA' / 'CUDNN'
    for root in sorted(nvidia.glob('v9*'), reverse=True):
        paths.append(root / 'bin')
        paths.extend(sorted((root / 'bin').glob('12.*'), reverse=True))
    return [path for path in dict.fromkeys(paths) if path.is_dir()]


CUDA_ERROR = 'CUDA 无法启动。请确认有 NVIDIA 显卡，并安装支持 CUDA 12 的驱动、cuBLAS 和 cuDNN 9。'


class SubtitleRuntime:
    def __init__(self, root):
        self.root = Path(root)
        self.lock = Lock()
        self.download_lock = Lock()
        self.device = ''
        self.whisper = self.translator = self.tokenizer = self.translator_languages = None
        self.dll_directories = None
        self.cuda_libraries = []
        self.cpu_threads = min(6, max(1, (os.cpu_count() or 2) - 2))

    def set_root(self, root):
        new_root = Path(root)
        with self.lock:
            if new_root == self.root:
                return
            self.root = new_root
            self.device = ''
            self.whisper = self.translator = self.tokenizer = self.translator_languages = None

    def dependencies(self):
        with self.lock:
            if self.dll_directories is None:
                paths = cuda_paths() if os.name == 'nt' else []
                self.dll_directories = [os.add_dll_directory(str(path)) for path in paths]
                if paths:
                    os.environ['PATH'] = os.pathsep.join([*(str(path) for path in paths), os.environ.get('PATH', '')])
        try:
            import ctranslate2
            import faster_whisper
            import sentencepiece
        except (ImportError, OSError) as error:
            raise SubtitleError('缺少本地字幕推理组件。请使用带字幕功能的发行包。') from error
        return ctranslate2, faster_whisper, sentencepiece

    def choose_device(self, mode):
        ct2, _, _ = self.dependencies()
        if mode == 'cpu':
            return 'cpu'
        try:
            if ct2.get_cuda_device_count() > 0 and 'int8_float16' in ct2.get_supported_compute_types('cuda', 0):
                self.check_cuda_libraries()
                return 'cuda'
        except (OSError, RuntimeError, ValueError):
            pass
        if mode == 'cuda':
            raise SubtitleError(CUDA_ERROR)
        return 'cpu'

    def check_cuda_libraries(self):
        if os.name != 'nt':
            return
        from ctypes import WinDLL

        with self.lock:
            if self.cuda_libraries:
                return
            paths = [*cuda_paths(), *(Path(path) for path in os.get_exec_path() if path)]
            libraries = []
            for name in ('cublasLt64_12.dll', 'cublas64_12.dll', 'cudnn64_9.dll', 'cudnn_ops64_9.dll'):
                candidate = next((path / name for path in paths if (path / name).is_file()), name)
                libraries.append(WinDLL(str(candidate)))
            self.cuda_libraries = libraries

    def ensure_models(self, stopped, notify):
        with self.download_lock:
            check_cancel(stopped)
            if not models_ready(self.root):
                install_models(self.root, stopped, notify)

    def load(self, device, translate):
        # Dependencies are loaded before taking the inference lock in generate().
        import ctranslate2
        from faster_whisper import WhisperModel
        from sentencepiece import SentencePieceProcessor

        if self.device != device:
            self.whisper = self.translator = self.translator_languages = None
            self.device = device
        compute_type = 'int8_float16' if device == 'cuda' else 'int8'
        if self.whisper is None:
            self.whisper = WhisperModel(str(self.root / 'whisper-small'), device=device,
                                        compute_type=compute_type, cpu_threads=self.cpu_threads,
                                        local_files_only=True)
        if translate and self.translator is None:
            folder = self.root / 'm2m100-418m'
            self.tokenizer = SentencePieceProcessor(model_file=str(folder / 'sentencepiece.bpe.model'))
            self.translator = ctranslate2.Translator(str(folder), device=device, compute_type=compute_type,
                                                    intra_threads=self.cpu_threads)
            try:
                vocab = json.loads((folder / 'shared_vocabulary.json').read_text(encoding='utf-8'))
                self.translator_languages = {token for token in vocab
                                             if isinstance(token, str) and token.startswith('__') and token.endswith('__')}
            except (OSError, ValueError):
                self.translator_languages = None

    def generate(self, audio, language, device, stopped):
        with self.lock:
            check_cancel(stopped)
            self.load(device, False)
            detected = language or None
            segments, info = self.whisper.transcribe(audio, language=detected, beam_size=3,
                                                     condition_on_previous_text=False)
            rows = []
            for segment in segments:
                check_cancel(stopped)
                text = segment.text.strip()
                if text and segment.end > segment.start:
                    rows.append((segment.start, segment.end, text))
            lang = LANGUAGE_ALIASES.get(info.language, info.language)
            if not rows or lang in DIRECT_CHINESE:
                return rows
            self.load(device, True)
            source = f'__{lang}__'
            if self.translator_languages is not None and source not in self.translator_languages:
                return rows
            inputs = [[source, *self.tokenizer.encode(text, out_type=str), '</s>'] for _, _, text in rows]
            translated = self.translator.translate_batch(inputs, target_prefix=[['__zh__']] * len(inputs),
                                                         beam_size=2, max_decoding_length=180)
            return [(start, end, self.tokenizer.decode(result.hypotheses[0][1:]).strip() or original)
                    for (start, end, original), result in zip(rows, translated)]
