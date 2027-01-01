"""Each document in its own process: laying one out uses a whole core and cannot be interrupted from a thread.

This way the server keeps answering, whatever goes over the time is killed, and a document that runs out of memory does
not take the others with it.
"""

import asyncio
import multiprocessing
import threading
import time

from app.rendering.render import File, Job, render

# A clean process that already has everything imported, from which each document's is copied: it starts in milliseconds
# and without this server's threads. Windows does not have it (only for development).
_METHOD = "forkserver" if "forkserver" in multiprocessing.get_all_start_methods() else "spawn"
# How often it checks whether the caller has left.
_CHECK_SECONDS = 0.2


class RenderTimeout(Exception):
    pass


class Renderer:
    def __init__(self, max_pages: int, timeout_seconds: float, max_parallel: int):
        self._max_pages = max_pages
        self._timeout = timeout_seconds
        self._turns = asyncio.Semaphore(max_parallel)
        self._context = multiprocessing.get_context(_METHOD)
        if _METHOD == "forkserver":
            self._context.set_forkserver_preload(["app.rendering.render"])

    async def render(self, job: Job) -> File:
        """The time includes the wait for its turn."""
        deadline = time.monotonic() + self._timeout
        try:
            await asyncio.wait_for(self._turns.acquire(), self._timeout)
        except TimeoutError:
            raise RenderTimeout from None
        abandoned = threading.Event()
        work = asyncio.ensure_future(asyncio.to_thread(self._run, job, deadline, abandoned))
        # The turn is given back when the process ends, not when the caller leaves.
        work.add_done_callback(self._finished)
        try:
            return await asyncio.shield(work)
        except asyncio.CancelledError:
            abandoned.set()
            raise

    def _finished(self, work: asyncio.Future) -> None:
        self._turns.release()
        work.exception()  # Read, so that asyncio does not warn about the one of a caller that left

    def _run(self, job: Job, deadline: float, abandoned: threading.Event) -> File:
        receiver, sender = self._context.Pipe(duplex=False)
        process = self._context.Process(target=_child, args=(sender, job, self._max_pages), daemon=True)
        process.start()
        sender.close()
        try:
            while not receiver.poll(_CHECK_SECONDS):
                if abandoned.is_set() or time.monotonic() > deadline:
                    raise RenderTimeout
            result = receiver.recv()
        except EOFError:
            raise RuntimeError("The process ended without a result") from None
        finally:
            process.kill()
            process.join()
            process.close()
            receiver.close()
        if isinstance(result, Exception):
            raise result
        return result


def _child(sender, job: Job, max_pages: int) -> None:
    try:
        result = render(job, max_pages)
    except Exception as error:
        result = error
    sender.send(result)
