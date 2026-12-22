"""Single-process cache-aside experiment for nonfinancial, JSON-safe reads."""
import json
import threading

from redis.exceptions import RedisError


class Cache:
    """Share one instance among readers and writers. Configure timeouts on client."""

    def __init__(self, client, ttl=60):
        if not isinstance(ttl, int) or ttl < 1:
            raise ValueError("ttl must be a positive number of seconds")
        self.client = client
        self.ttl = ttl
        self._locks = [threading.Lock() for _ in range(64)]
        self._dirty = set()

    def _lock(self, key):
        return self._locks[hash(key) % len(self._locks)]

    def invalidate(self, key):
        """Call after DB commit. A failed deletion forces a fresh load on recovery."""
        with self._lock(key):
            self._dirty.add(key)
            try:
                self.client.delete(key)
            except RedisError:
                return False
            self._dirty.discard(key)
            return True

    def get(self, key, load):
        # Serialize fills and invalidation for this key, including the DB read.
        with self._lock(key):
            if key not in self._dirty:
                try:
                    raw = self.client.get(key)
                except RedisError:
                    return load(), "fallback"
                if raw is not None:
                    return json.loads(raw), "hit"

            value = load()
            try:
                stored = self.client.set(key, json.dumps(value), ex=self.ttl)
            except RedisError:
                return value, "fallback"
            if not stored:
                return value, "fallback"
            self._dirty.discard(key)
            return value, "miss"
