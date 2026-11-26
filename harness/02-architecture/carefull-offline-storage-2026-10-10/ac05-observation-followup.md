# AC05 observation follow-up — architecture consultation

Date: 2026-10-12, Asia/Seoul. Product task `carefull-offline-storage-2026-10-10`; Orca task `task_8132af676452`, dispatch `ctx_0b9ae04bad2c`. Stage owner Codex GPT-6.1 Sol: Orca launch requested/effective both `gpt-6.1-sol`, effort high ([receipt](ac05-observation-followup-evidence/launch-model-receipt.json)). No subworkers launched.

**Verdict: BLOCKED_ENV under unchanged acceptance. Consultation complete; AC05 iOS runtime remains UNVERIFIED, not PASS.** Packet access is proven. Current capability evidence and native-process/window/privacy qualification are incomplete; administrator authentication alone cannot close them. This is not a finding that product networking occurs, and not a claim that every API must be traced directly.

## Fixed inputs and acceptance boundary

Read [AGENTS.md](../../../AGENTS.md), [Architecture SKILL](../SKILL.md) and review sections, [approved Planning scope](../../01-planning/carefull-offline-storage-2026-10-10/scope.md), [final design](design.md), and [Implementation plan](../../03-implementation/carefull-offline-storage-2026-10-10/plan.md), including its final BLOCKED status. Candidate manifest SHA-256 is `37af9f6aedafeb3b1d0a90ff722aac034d02c6eb018788e9065de45e57ccc618`; fresh read-only verification found **160 files / 0 mismatches** ([evidence](ac05-observation-followup-evidence/candidate-verification.txt)). Installed binary identity is not proven by a source manifest and must be recorded by the runtime owner.

Design §8/§11 permits **a process-attributed socket/packet observer plus a complete capability audit and synthetic known-attempt control**, spanning the installed write/restart flow and both PIDs; or supported Simulator-local isolation with same-process attempted-connection control. Host network disconnection and sampling alone are prohibited. The design explicitly permits packet observation: observing every framework API invocation is **not** a new unconditional requirement. A complete audit can exclude paths that packet observation cannot see; unresolved application-triggered paths cannot simply be treated as excluded.

Implementation reports other Self-Check gates passing run 2; Review/QA have not started. No full tests/builds were repeated. Product/source/tests/configuration, Planning, old final design/reports, privileges, SIP and network settings remain unchanged. No new capture, app/control execution, helper implementation, credentials, commits, agents, Review or QA occurred. Writes are this report and its dedicated evidence directory.

## Human positive control: proof and limits

Human Terminal ran `/private/tmp/carefull-network-access-check-2026-10-12.sh`. Original durable logs `/private/tmp/carefull-capture-check.7luDdX` were copied byte-for-byte: [capture](ac05-observation-followup-evidence/positive-control-capture.txt), [sender](ac05-observation-followup-evidence/positive-control-control.txt), [result](ac05-observation-followup-evidence/positive-control-result.txt).

The existing wizard authenticated in the human Terminal, then ran:

```sh
sudo -n /usr/sbin/tcpdump -i pktap,lo0 -p -n -l -k NP -c 1 \
  'udp and dst host 127.0.0.1 and dst port 54329'
```

Recorded proof:

```text
listening on pktap,lo0, link-type PKTAP (Apple DLT_PKTAP), snapshot length 524288 bytes
09:32:08.838308 (proc python3.11:13386) IP 127.0.0.1.51199 > 127.0.0.1.54329: UDP, length 24
1 packet captured
4 packets received by filter
0 packets dropped by kernel
synthetic_control_pid=13386
CAPTURE_ACCESS_PASS: one synthetic loopback packet captured; iOS acceptance NOT_YET_VERIFIED
```

This proves privileged PKTAP access in that human session, one known UDP loopback packet, and reported packet PID equal to the sender PID. `-c 1` ended observation early: received=4 is not four network attempts, and captured=1 is not a complete stream. The reported kernel-drop count covers only this brief control. Tcpdump documents OS-dependent counter semantics and possible zero when loss information is unavailable ([local manual](ac05-observation-followup-evidence/tcpdump-local-manual.txt)).

It does not prove native iosApp attribution, effective-PID attribution, IPv6/non-loopback/tunnel coverage, restart coverage, failed pre-packet calls, XPC delegation, or installed AC03 flow success under observation. This is an observer positive control, also a negative control against a no-attempt assertion; it is not a same-native-app isolation control.

Fresh local checks: macOS 26.6.2 / 25G83; tcpdump 4.99.1 / Apple 158; libpcap 1.10.1; SIP enabled; `/dev/bpf0` root/wheel mode 0600. Agent `sudo -n /usr/bin/true` exits 1, password required ([log](ac05-observation-followup-evidence/agent-sudo-access.txt)). Human tty/session authentication does not transfer to this worker; the old wizard's `sudo -v` is not an Orca privilege solution. Do not request another generic `sudo -v`.

## Original-criterion assessment of PKTAP plus audit

PKTAP is a plausible **packet component** of the method allowed by §11, not a universal network-attempt counter. Apple describes packet traces as traffic through an interface ([Recording a Packet Trace](https://developer.apple.com/documentation/network/recording-a-packet-trace)). Its manual supports `pid/proc` and `epid/eproc`; `pktap,all` includes loopback and tunnels, unlike default interface selection.

| Gap | Why packets alone miss it | Can existing acceptance cover it? |
|---|---|---|
| Failed calls before a packet | A connect invocation may reject arguments/descriptors/resources before transmission; UDP connect need not emit data. [Apple connect(2)](https://developer.apple.com/library/archive/documentation/System/Conceptual/ManPages_iPhoneOS/man2/connect.2.html) | Yes, if complete audit excludes such application call paths; otherwise an appropriate event channel/control is needed |
| Cached/cancelled/failed framework request | A requested operation may produce zero bytes | Yes, if relevant initiating code/framework paths are excluded; byte counts alone do not exclude them |
| DNS/XPC/delegated work | A daemon packet may not carry original app identity; an initiated operation may yield no packet | Yes only with grounded capability/path disposition or adequate attributed observation; effective PID is useful metadata, not an all-delegation guarantee |
| Start/restart gaps | Attach-after-launch or PID1-only filtering can miss activity | Prearmed collection plus both lifecycle identities and controls; no sampling fallback |
| Loss/unknown attribution | Zero recorded packets can conceal missing events | Final loss diagnostics, control outcomes and unknown attribution must be accounted for |

The current source regex and `ios-symbols` audit constrain known direct imports in app executable, debug dylib and SQLCipher; the compiled control checks socket/getaddrinfo. They do **not yet establish design §11's complete capability audit**: no recorded closure of relevant loaded/linked system framework paths, Objective-C/dynamic dispatch, dynamic lookup, all socket/DNS entry paths, or application-triggered XPC networking. No installed runtime image inventory or path-by-path disposition exists in the supplied evidence. This does not require an exhaustive proof about all unrelated system processes: identify app-triggered paths and exclude or observe those relevant to the flow. Direct no-import evidence must not be promoted to transitive closure.

Therefore **finite PKTAP plus a genuinely completed audit could satisfy the original packet-observer alternative despite explicit packet limits**. The currently supplied audit plus Python control cannot. Root privilege removes access failure only, not incomplete audit/native attribution/lifecycle coverage. No acceptance-complete method is ready today.

### Process filtering: transient delivery versus retained evidence

Apple tcpdump-158 parses `-Q` metadata filters and evaluates them after packets reach userspace, before rejected packets are dumped. See [versioned Apple source](https://github.com/apple-oss-distributions/tcpdump/blob/tcpdump-158/tcpdump/tcpdump.c) and [excerpt](ac05-observation-followup-evidence/apple-tcpdump158-metadata-filter-excerpt.txt).

Consequently `pktap,all -Q 'pid=… or epid=…'` can prevent unrelated packet **records from being printed/saved**, but does not establish that unrelated packet data never traverses kernel/capture/userspace buffers. These are distinct claims. This is not proof that broad unrelated files must be retained; post-capture file filtering is unnecessary and prohibited. If the instruction “no capture of unrelated traffic” means no transient acquisition at all, this simple command fails that boundary. If the permitted boundary is target-only retained/exported evidence, a verified pre-dump filter can meet that narrower retention boundary; do not silently assume this interpretation resolves the task's strict wording. No broad trace was made.

Do not use host-wide raw pcap followed by offline PID filtering, `--all-processes`, guessed PKTAP byte offsets, or uncontrolled name matches. Packet privacy scope must be settled and verified before the installed run. The existing tiny loopback filter remains suitable only for its known control, not arbitrary application egress.

## Supported alternatives: bounded conclusion

- **Instruments Network / HTTP Traffic:** installed template confirmed. Apple documents process-attributed URL loading activity, cache hits, errors and initiated background traffic ([WWDC21](https://developer.apple.com/videos/play/wwdc2021/10212/)). This is a concrete supported supplemental channel for an audit-unexcluded URL loading path, not proof of every BSD/Network.framework/XPC call. Native controls, capture-time target scope, exported events and restart continuity have not been qualified.
- **System Trace / DTrace:** installed System Trace and PID attach are advertised in local xctrace help. These can investigate syscall initiation/return if relevant probes qualify, but protected system-service tracing remains limited even as root ([Apple SIP runtime protection](https://developer.apple.com/library/archive/documentation/Security/Conceptual/System_Integrity_Protection_Guide/RuntimeProtections/RuntimeProtections.html)). Do not disable SIP or expand to unrelated processes. Listing a template is not successful qualification.
- **Simulator-local isolation:** no supported installed-flow blocker is established here. `sandbox-exec` is deprecated ([local manual](ac05-observation-followup-evidence/sandbox-exec-local-manual.txt)); wrapping simctl does not prove the Simulator service's spawned app inherits policy. Direct executable launch, re-signing/retargeting, injected/private sandbox calls and network entitlements are not substituted for approved installed launch. Local Network privacy is explicitly unsupported in Simulator ([TN3179](https://developer.apple.com/documentation/technotes/tn3179-understanding-local-network-privacy)). Apple documents device conditioning and system-wide conditions, not proof of an available Simulator-only policy on this host ([WWDC19](https://developer.apple.com/videos/play/wwdc2019/422/)). New Network Extension deployment requires capabilities/setup ([Apple documentation](https://developer.apple.com/documentation/networkextension/content-filter-providers)); none is already available/qualified here.

These assessments establish current readiness limits, not impossibility for every future environment. No further tooling survey/install/environment change is needed to conclude this consultation.

## Finite implementation/collector integration contract

Root routes any harness change to authenticated Claude Sonnet 5.5 Implementation. This consultation implements none. Stop at an unmet prerequisite before repeating an expensive installed flow.

1. Record candidate and installed app/image UUIDs/hashes, Simulator UDID, bundle, architecture, relevant dependency/framework paths and capability exclusions/UNKNOWNs. Require exact app PID identity for both lifetimes; distinguish application from XCTest runner and unrelated name collisions. A source manifest alone is not binary identity.
2. Qualify target-only evidence scope before collection. If strict no-transient-capture applies, require an upstream scoped mechanism or remain BLOCKED; a `-Q` pre-dump filter proves retention scope only. Do not save raw unrelated traffic or broaden daemon collection to solve attribution.
3. Separate control phase from clean measurement. Require a known synthetic packet attempt **from a native installed application PID** and independently match PID/metadata, including post-relaunch PID. Python/curl validates tooling but not native attribution. Control can be app-hosted/debug harness work assigned by root; the frozen storage-debug options contain no network control today. Do not privately inject a policy or alter the candidate in this consultation. If controls change source/tests/harness, refresh candidate and follow normal Review/QA ownership.
4. Include short-lived/IPv4/IPv6 and effective/delegated controls only where needed for the selected coverage and audit-unexcluded paths. A deterministic pre-packet failure demonstrates the packet channel's blind spot; it is not an automatic rejection of the design-permitted packet method if that path is excluded by the completed audit. If a path remains UNKNOWN, qualify an appropriate event/control or remain BLOCKED. Deliberate activity is a negative control against a no-network conclusion; a clean no-attempt interval is the observer negative control. Loopback refusal may emit SYN/RST and must not be mislabeled a no-packet call.
5. Use a **15-minute maximum session**, shorter per-control/action deadlines and fixed outputs. No unbounded retries. Missing native control, malformed output, target mismatch, unexpected collector exit or window gap => non-PASS. If isolation is used instead, actual native requests must fail under policy before/after restart while host connectivity remains unchanged; an offline flag is insufficient.
6. Human starts **only the specific reviewed privileged collector once in their own Terminal**, entering password directly to sudo. A long-lived collector retains its own privilege and enforces shutdown; workers remain unprivileged and run only the approved installed flow. Do not sudo the verifier, build, agent or UI runner. No per-restart reauthentication; no sudoers/BPF/SIP/network changes.
7. Implementation must first supply actual collector source/hash, fixed invocation, target manifest, typed lifecycle registration/STOP mechanism and watchdog. Privileged code may start/stop only its own predetermined collectors and validate target registrations; it must not execute arbitrary worker commands or kill supplied arbitrary PIDs. If the qualified observer works unprivileged, omit sudo entirely.
8. Collector publishes READY only after scope/events are armed, with session/deadline/identity. Workers then run the control phase and a separately marked clean window: meals → schedule → taken result → explicit terminate → relaunch → retained-value assertions using approved fixture/namespace/date. Record actions/screenshots and both PID lifetimes. Cover before first app execution through final post-relaunch assertion. PID attach after execution or PID1-only scope is insufficient. Local simctl advertises `--wait-for-debugger`, but attach/resume across existing UI launch must actually be proven before relying on suspension; no supported behavior is invented here.
9. Flush/STOP and final counters must be obtained without a second human authentication; collector deadline handles disconnection. Distinguish kernel packet losses, expected metadata-filter exclusions, tracing buffer/producer/consumer loss, truncation, unknown attribution and parser error. DTrace exit 0 alone can still contain drops/errors ([local manual](ac05-observation-followup-evidence/dtrace-local-manual.txt)). Zero bytes and zero kernel drops are not zero attempts.
10. Integration outputs: candidate/binary/session manifest, audit dispositions, READY/start/end/STOP, app PID lifecycle, control expected/actual, packet observations and any required event entry/return/error separately, final losses, action evidence and result reason. Preserve verifier `1` for real flow/attributable networking failure, `3` for unqualified/incomplete environment, `0` only for the completed approved method and successful installed flow. No PASS from access/control/audit/empty trace alone. Changed candidate returns through Implementation → Review → affected QA.

This is a bounded integration specification, not an implemented collector or instruction to authenticate now. No packet command for the full flow is represented as safe/ready merely because the Python control worked.

## One fallback proposal for explicit user decision

If root cannot close the audit/coverage and strict transient-capture gaps under existing §11, return the following **single replacement method proposal** to the user, rather than infer approval from “resume through QA”:

> For this Simulator AC05 run, accept successful installed AC03 write/restart flow plus a complete audit of application-owned source, binaries and direct dependencies, and continuous zero app-PID/effective-PID attributed packet evidence; explicitly leave unexcluded system-framework/XPC/pre-packet attempts UNVERIFIED. Permit transient packet delivery required by tcpdump's process filter, while retaining/exporting only target-matching metadata and no unrelated packet records or payloads. Preserve native app-PID controls for both lifetimes, bounded collection, all interface/IPv4/IPv6 scope, final drop/error accounting, fail-on-observed-app-traffic, and unchanged host networking.

This narrowly changes the evidentiary conclusion from the current no-attempt-plus-complete-capability basis to **no attributed packets plus bounded direct audit**, and explicitly resolves the transient-delivery privacy boundary. It would prove less: it cannot establish all failed/delegated attempts or actual Simulator offline state. It is **not approved**, not a waiver already applied, and must be recorded by root/user before any changed-method PASS. No separate proposal to change device, install policies or disable the host is made.

## Remaining human step / handoff

**No additional human authentication currently resolves the blocker.** Root first chooses either finite qualification within existing acceptance or the explicit fallback decision above. If a qualified collector is implemented, the human's only step is to run its reviewed, hash-identified, target-scoped privileged invocation once in their Mac Terminal and leave it active until its own completion/deadline while unprivileged workers run the named flow. A real runnable invocation cannot be supplied today because no qualified collector exists; the old tiny-control wizard is not it. Do not ask the human to repeat generic sudo cache warming.

Architecture consultation status **NEEDS_CONTEXT / BLOCKED_ENV**, not ACCEPTANCE_UNCHANGED_METHOD_READY. Consultation outcome succeeded; pipeline remains blocked. AC05 Android/static iOS and all other AC states remain prior Implementation evidence, not new Review/QA PASS. Next owner: coordinator → Claude Sonnet 5.5 for concrete authorized harness qualification, or root/user for the single changed-method proposal. Review/QA not launched here.

Review checklist: scope/structure OK; security/platform and operational evidence UNKNOWN as detailed; product state/storage/sync/time/content/UX N/A because unchanged. Verification performed: existing synthetic logs, official sources/local manuals/help, model receipt, 160-file source identity. NOT_RUN: native controls, new capture, installed observed flow, isolation, full tests/builds, Review/QA. Evidence directory `ac05-observation-followup-evidence/` contains the copied synthetic logs and read-only local/tool records; no unrelated user traffic evidence.
