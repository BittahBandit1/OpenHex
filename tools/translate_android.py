# Runs the framework's translator (recomp_w32.py) on Android, where Python's multiprocessing pools can't work (no POSIX
# named semaphores): its worker pool is replaced by plain fork()ed workers that hand back results through files.
# Usage: python translate_android.py <recomp_w32.py dir> <recomp_w32.py arguments...>
import os, sys, pickle, tempfile, traceback
sys.path.insert(0, sys.argv[1])
import recomp_w32 as R

class ForkPool:
    def __init__(self, n): self.n = max(1, n)
    def __enter__(self): return self
    def __exit__(self, *a): return False
    def imap(self, fn, items):
        items = list(items); d = tempfile.mkdtemp(); pids = []
        for k in range(self.n):
            pid = os.fork()
            if pid == 0:
                try:
                    out = []
                    for i in range(k, len(items), self.n):
                        out.append((i, fn(items[i])))
                        print("  worker %d: chunk %d of %d" % (k, i + 1, len(items)), flush=True)
                    with open(os.path.join(d, str(k)), "wb") as f: pickle.dump(out, f)
                    os._exit(0)
                except BaseException:
                    traceback.print_exc(); sys.stdout.flush(); os._exit(1)
            pids.append(pid)
        for p in pids:
            if os.waitpid(p, 0)[1]: raise SystemExit("a translator worker failed")
        res = {}
        for k in range(self.n):
            with open(os.path.join(d, str(k)), "rb") as f: res.update(dict(pickle.load(f)))
            os.remove(os.path.join(d, str(k)))
        os.rmdir(d)
        for i in range(len(items)): yield res[i]

class Ctx:
    def Pool(self, n): return ForkPool(n)
R.mp.get_context = lambda kind=None: Ctx()
sys.argv = [R.__file__] + sys.argv[2:]
R.main()
