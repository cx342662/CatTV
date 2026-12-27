import Foundation

// URLSession can deliver an entire TS/fMP4 block at once. Keep the delegate
// queue non-blocking and let each downstream consumer throttle just its task.
final class MediaBlockDelegate: NSObject, URLSessionDataDelegate, @unchecked Sendable {
    fileprivate enum Event: Sendable {
        case head(HTTPURLResponse)
        case block(Data)
    }
    fileprivate typealias Events = AsyncThrowingStream<Event, Error>
    private final class Channel {
        let output: Events.Continuation
        let policy: MediaRedirectPolicy
        var buffered = 0
        var paused = false
        init(_ output: Events.Continuation, policy: MediaRedirectPolicy) {
            self.output = output
            self.policy = policy
        }
    }
    let privateLibrary: Bool
    init(privateLibrary: Bool = false) {
        self.privateLibrary = privateLibrary
        super.init()
    }

    private let lock = NSLock()
    private var channels: [Int: Channel] = [:]

    fileprivate func start(_ task: URLSessionDataTask, policy: MediaRedirectPolicy) -> Events {
        Events { output in
            // Cancellation can happen before the first response, in a probe
            // or in the middle of a paused segment. Do not wait for a later
            // delegate callback to stop upstream delivery.
            output.onTermination = { [weak task] reason in
                if case .cancelled = reason { task?.cancel() }
            }
            self.lock.lock()
            self.channels[task.taskIdentifier] = Channel(output, policy: policy)
            self.lock.unlock()
            task.resume()
        }
    }

    private func channel(_ task: URLSessionTask) -> Channel? {
        lock.lock(); defer { lock.unlock() }
        return channels[task.taskIdentifier]
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        // Private library requests reject redirects, including same-host ones.
        guard !privateLibrary, let policy = channel(task)?.policy else { completionHandler(nil); return }
        policy.urlSession(session, task: task, willPerformHTTPRedirection: response,
                          newRequest: request, completionHandler: completionHandler)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive response: URLResponse,
                    completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
        guard let output = channel(dataTask)?.output, let http = response as? HTTPURLResponse else {
            completionHandler(.cancel)
            return
        }
        output.yield(.head(http))
        completionHandler(.allow)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        guard !data.isEmpty else { return }
        lock.lock()
        guard let pipe = channels[dataTask.taskIdentifier] else { lock.unlock(); return }
        // Even callbacks queued before suspend must obey a hard upper bound.
        guard data.count <= 8 * 1024 * 1024 - pipe.buffered else {
            channels.removeValue(forKey: dataTask.taskIdentifier)
            lock.unlock()
            dataTask.cancel()
            pipe.output.finish(throwing: URLError(.dataLengthExceedsMaximum))
            return
        }
        pipe.buffered += data.count
        if !pipe.paused && pipe.buffered >= 512 * 1024 {
            pipe.paused = true
            dataTask.suspend()
        }
        lock.unlock()
        pipe.output.yield(.block(data))
    }

    fileprivate func consumed(_ count: Int, by task: URLSessionTask) {
        lock.lock(); defer { lock.unlock() }
        guard let pipe = channels[task.taskIdentifier] else { return }
        pipe.buffered -= count
        if pipe.paused && pipe.buffered <= 128 * 1024 {
            pipe.paused = false
            task.resume()
        }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        lock.lock()
        let pipe = channels.removeValue(forKey: task.taskIdentifier)
        lock.unlock()
        pipe?.output.finish(throwing: error)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask,
                    willCacheResponse response: CachedURLResponse,
                    completionHandler: @escaping (CachedURLResponse?) -> Void) {
        SegmentCachePolicy().urlSession(session, dataTask: dataTask, willCacheResponse: response, completionHandler: completionHandler)
    }
}

struct MediaUpstream {
    let task: URLSessionTask
    let response: HTTPURLResponse
    private var delegate: MediaBlockDelegate?
    private var events: MediaBlockDelegate.Events.Iterator?
    private var bytes: URLSession.AsyncBytes.AsyncIterator?

    static func open(_ request: URLRequest, session: URLSession, policy: MediaRedirectPolicy?) async throws -> Self {
        try Task.checkCancellation()
        if let policy, let delegate = session.delegate as? MediaBlockDelegate {
            let task = session.dataTask(with: request)
            var events = delegate.start(task, policy: policy).makeAsyncIterator()
            do {
                let first = try await events.next()
                try Task.checkCancellation()
                guard case .head(let response)? = first else { throw URLError(.badServerResponse) }
                return Self(task: task, response: response, delegate: delegate, events: events)
            } catch {
                task.cancel()
                try Task.checkCancellation()
                throw error
            }
        }
        // Keep existing paired-helper and injected sessions' delegates intact.
        let (stream, raw) = try await session.bytes(for: request, delegate: policy)
        if Task.isCancelled {
            stream.task.cancel()
            throw CancellationError()
        }
        guard let response = raw as? HTTPURLResponse else {
            stream.task.cancel()
            throw URLError(.badServerResponse)
        }
        return Self(task: stream.task, response: response, bytes: stream.makeAsyncIterator())
    }

    mutating func next(probing: Bool = false) async throws -> Data? {
        try Task.checkCancellation()
        if let delegate {
            guard let event = try await events?.next() else {
                try Task.checkCancellation()
                return nil
            }
            guard case .block(let data) = event else { throw URLError(.badServerResponse) }
            delegate.consumed(data.count, by: task)
            return data
        }
        let task = self.task
        return try await withTaskCancellationHandler {
            let limit = probing ? 512 : 32_768
            var data = Data(capacity: limit)
            while data.count < limit, let byte = try await bytes?.next() { data.append(byte) }
            try Task.checkCancellation()
            return data.isEmpty ? nil : data
        } onCancel: {
            task.cancel()
        }
    }
}
