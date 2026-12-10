import XCTest
import Darwin

/// AC-05 observer qualification control, executed INSIDE the installed app process (the unit-test bundle is hosted by
/// `iosApp`, so packets sent here carry the app's own process name and PID, and a relaunch gets a new PID).
/// It is not part of the normal suite: `scripts/ios_ac05_session.py` runs it alone (`-only-testing`) with the endpoints in
/// `TEST_RUNNER_CAREFULL_AC05_*` variables, and the normal run skips it (`-skip-testing`). It sends only to loopback endpoints
/// opened by the verifier; it is test-only code and is not linked into the app or Release builds.
final class NetworkControlHostedTests: XCTestCase {
    private func int(_ key: String) -> Int? { Int(ProcessInfo.processInfo.environment[key] ?? "") }

    func testSendsSyntheticLoopbackPacketsFromTheAppProcess() throws {
        let env = ProcessInfo.processInfo.environment
        guard env["CAREFULL_AC05_CONTROL"] == "1", let udp4 = int("CAREFULL_AC05_UDP4_PORT"),
              let udp6 = int("CAREFULL_AC05_UDP6_PORT"), let tcp4 = int("CAREFULL_AC05_TCP4_PORT") else {
            XCTFail("AC05 control is run only by scripts/ios_ac05_session.py with its endpoint variables")
            return
        }
        let pid = getpid()
        NSLog("AC05_CONTROL begin pid=%d", Int(pid))
        let payload = [UInt8]("carefull-ac05-control".utf8)

        var a4 = sockaddr_in()
        a4.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
        a4.sin_family = sa_family_t(AF_INET)
        a4.sin_port = in_port_t(UInt16(udp4).bigEndian)
        a4.sin_addr.s_addr = inet_addr("127.0.0.1")
        let s4 = socket(AF_INET, SOCK_DGRAM, 0)
        XCTAssertGreaterThanOrEqual(s4, 0)
        let sent4 = withUnsafePointer(to: &a4) { p in
            p.withMemoryRebound(to: sockaddr.self, capacity: 1) { sendto(s4, payload, payload.count, 0, $0, socklen_t(MemoryLayout<sockaddr_in>.size)) }
        }
        close(s4)
        XCTAssertEqual(sent4, payload.count)
        NSLog("AC05_CONTROL sent kind=udp4 pid=%d port=%d", Int(pid), udp4)
        Thread.sleep(forTimeInterval: 0.7)

        var a6 = sockaddr_in6()
        a6.sin6_len = UInt8(MemoryLayout<sockaddr_in6>.size)
        a6.sin6_family = sa_family_t(AF_INET6)
        a6.sin6_port = in_port_t(UInt16(udp6).bigEndian)
        inet_pton(AF_INET6, "::1", &a6.sin6_addr)
        let s6 = socket(AF_INET6, SOCK_DGRAM, 0)
        XCTAssertGreaterThanOrEqual(s6, 0)
        let sent6 = withUnsafePointer(to: &a6) { p in
            p.withMemoryRebound(to: sockaddr.self, capacity: 1) { sendto(s6, payload, payload.count, 0, $0, socklen_t(MemoryLayout<sockaddr_in6>.size)) }
        }
        close(s6)
        XCTAssertEqual(sent6, payload.count)
        NSLog("AC05_CONTROL sent kind=udp6 pid=%d port=%d", Int(pid), udp6)
        Thread.sleep(forTimeInterval: 0.7)

        // short-lived TCP: connect, one write, immediate close (the verifier's listener accepts and closes too)
        var t4 = sockaddr_in()
        t4.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
        t4.sin_family = sa_family_t(AF_INET)
        t4.sin_port = in_port_t(UInt16(tcp4).bigEndian)
        t4.sin_addr.s_addr = inet_addr("127.0.0.1")
        let st = socket(AF_INET, SOCK_STREAM, 0)
        XCTAssertGreaterThanOrEqual(st, 0)
        let rc = withUnsafePointer(to: &t4) { p in
            p.withMemoryRebound(to: sockaddr.self, capacity: 1) { connect(st, $0, socklen_t(MemoryLayout<sockaddr_in>.size)) }
        }
        XCTAssertEqual(rc, 0)
        _ = send(st, payload, payload.count, 0)
        close(st)
        NSLog("AC05_CONTROL sent kind=tcp4 pid=%d port=%d", Int(pid), tcp4)
        Thread.sleep(forTimeInterval: 1.0)
        NSLog("AC05_CONTROL end pid=%d", Int(pid))
    }
}
