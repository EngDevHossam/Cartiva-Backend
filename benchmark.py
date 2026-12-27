"""Sample latency of the catalog on a local development instance."""
from time import perf_counter
from urllib.request import urlopen
from statistics import median
from math import ceil
from json import load

def fetch():
    start = perf_counter()
    with urlopen("http://127.0.0.1:8090/products?offset=0&limit=8",timeout=10) as result:
        assert len(load(result)) == 8
    return (perf_counter()-start)*1000

for _ in range(10):
    fetch()
samples = sorted(fetch() for _ in range(100))
print(f"100 sequential loopback requests, median {median(samples):.2f} ms, p95 {samples[ceil(.95*len(samples))-1]:.2f} ms")
