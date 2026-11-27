(() => {
    'use strict';

    const $ = (id) => document.getElementById(id);

    const KIND_COLORS = {
        CLASS: '#2dd4bf', INTERFACE: '#22d3ee', ENUM: '#60a5fa', RECORD: '#818cf8',
        ANNOTATION: '#c084fc', PACKAGE: '#a78bfa', FILE: '#94a3b8', METHOD: '#7dd3fc',
        CONSTRUCTOR: '#67e8f9', API_ENDPOINT: '#fb923c', DATABASE_TABLE: '#f472b6', TYPE: '#2dd4bf'
    };
    const EDGE_COLORS = {
        CALLS: '#2dd4bf', DEPENDS_ON: '#a78bfa', EXTENDS: '#fb923c', IMPLEMENTS: '#fb923c',
        USES_ENTITY: '#f472b6', ACCESSES_ENTITY: '#f472b6', HANDLED_BY: '#22d3ee',
        MAPS_TO_TABLE: '#f472b6', CONTAINS: '#475569'
    };
    const OUTCOME_CLASS = {
        PASSED: 'good', FAILED: 'bad', ERROR: 'bad', SKIPPED: 'warn', UNKNOWN: ''
    };
    const SEVERITY_COLOR = { HIGH: '#f87171', MEDIUM: '#fbbf24', LOW: '#8b97a8', INFO: '#22d3ee' };

    const state = {
        session: null,
        repos: [],
        repo: null,
        summary: null,
        cycles: null,
        view: 'ARCHITECTURE',
        groupBy: 'TYPE',
        tab: 'inspector',
        selectedNodeId: null,
        selectedGroupId: null,
        nodeCache: new Map(),
        detailCache: new Map(),
        inspectorHtml: '',
        flowRoot: null,
        flowPicker: false,
        pathTarget: null,
        pathsResult: null,
        affected: null,
        scenarios: [],
        scenario: null,
        versions: [],
        plans: [],
        report: null,
        runs: [],
        runBundle: null,
        certificate: null,
        execPlanId: null,
        execRunId: null,
        execTimer: null,
        highlightNodeIds: new Set(),
        hiddenKinds: new Set(),
        scenarioNodeCache: new Map(),
        arch: null,
        graphNodes: [],
        graphRawLinks: [],
        adjacency: new Map(),
        simulation: null,
        fitPending: false,
        userAdjusted: false,
        fitTimer: null,
        pollTimer: null
    };

    const KIND_LABELS = {
        CLASS: 'Class', INTERFACE: 'Interface', ENUM: 'Enum', RECORD: 'Record',
        ANNOTATION: 'Annotation', PACKAGE: 'Package', FILE: 'File', METHOD: 'Method',
        CONSTRUCTOR: 'Constructor', API_ENDPOINT: 'API', DATABASE_TABLE: 'Table', TYPE: 'Type'
    };
    const FLOW_STAGES = [
        { name: 'HTTP entry', color: '#fb923c' },
        { name: 'Controller', color: '#22d3ee' },
        { name: 'Validation', color: '#fbbf24' },
        { name: 'Service', color: '#2dd4bf' },
        { name: 'Policy', color: '#60a5fa' },
        { name: 'Repository', color: '#a78bfa' },
        { name: 'Entity', color: '#818cf8' },
        { name: 'Database', color: '#f472b6' },
        { name: 'Supporting', color: '#94a3b8' }
    ];

    let zoom = null;
    let rootGroup = null;
    let laneGroup = null;
    let linkGroup = null;
    let nodeGroup = null;
    let backdropRect = null;
    let resizeTimer = null;
    let searchTimer = null;
    let toastTimer = null;

    /* ---------------------------------------------------------------- utils */

    function esc(value) {
        return String(value == null ? '' : value).replace(/[&<>"']/g, (c) => ({
            '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
        }[c]));
    }

    function fmtDate(value) {
        if (!value) return '';
        const date = new Date(value);
        return Number.isNaN(date.getTime()) ? '' : date.toLocaleString();
    }

    function truncate(value, max) {
        const text = String(value == null ? '' : value);
        return text.length <= max ? text : text.slice(0, max - 1) + '…';
    }

    function kindBadge(kind) {
        const color = KIND_COLORS[kind] || '#8b97a8';
        return `<span class="kind-badge" style="--c:${color}">${esc(kind)}</span>`;
    }

    function toast(message, ok) {
        const el = $('toast');
        el.textContent = message;
        el.className = 'toast' + (ok ? ' ok' : '');
        clearTimeout(toastTimer);
        toastTimer = setTimeout(() => el.classList.add('hidden'), ok ? 2600 : 6000);
    }

    function safe(promise) {
        if (promise && typeof promise.catch === 'function') {
            promise.catch((error) => toast(error.message || 'Request failed'));
        }
        return promise;
    }

    class ApiError extends Error {
        constructor(message, status, code) {
            super(message);
            this.status = status;
            this.code = code;
        }
    }

    async function request(path, options = {}) {
        const headers = Object.assign({}, options.headers || {});
        const init = { method: options.method || 'GET', headers };
        if (state.session) headers.Authorization = 'Bearer ' + state.session.token;
        if (options.json !== undefined) {
            headers['Content-Type'] = 'application/json';
            init.body = JSON.stringify(options.json);
        } else if (options.body !== undefined) {
            init.body = options.body;
        }
        let response;
        try {
            response = await fetch(path, init);
        } catch (error) {
            throw new ApiError('Cannot reach the WASKEL API', 0, 'NETWORK');
        }
        if (response.status === 401 && !path.startsWith('/api/v1/auth/')) {
            signOut();
            throw new ApiError('Session expired. Sign in again.', 401, 'UNAUTHORIZED');
        }
        if (!response.ok) {
            let detail = 'Request failed (' + response.status + ')';
            let code = null;
            try {
                const problem = await response.json();
                detail = problem.detail || problem.message || detail;
                code = problem.code || problem.title || null;
            } catch (ignored) { /* non-JSON error */ }
            throw new ApiError(detail, response.status, code);
        }
        if (response.status === 204) return null;
        const text = await response.text();
        return text ? JSON.parse(text) : null;
    }

    function repoPath(suffix) {
        return '/api/v1/repositories/' + state.repo.id + (suffix || '');
    }

    /* ---------------------------------------------------------------- auth */

    function showApp() {
        $('auth-overlay').classList.add('hidden');
        $('app').classList.remove('hidden');
    }

    function showAuth() {
        $('app').classList.add('hidden');
        $('auth-overlay').classList.remove('hidden');
    }

    function signOut() {
        state.session = null;
        sessionStorage.removeItem('waskel.session');
        stopPolling();
        if (state.simulation) state.simulation.stop();
        state.repo = null;
        state.repos = [];
        state.selectedNodeId = null;
        showAuth();
    }

    function setAuthMode(mode) {
        state.authMode = mode;
        const login = mode === 'login';
        $('auth-tab-login').classList.toggle('active', login);
        $('auth-tab-register').classList.toggle('active', !login);
        $('auth-name-row').classList.toggle('hidden', login);
        $('auth-submit').textContent = login ? 'Sign in' : 'Create account';
        $('auth-password').autocomplete = login ? 'current-password' : 'new-password';
        $('auth-error').textContent = '';
    }

    async function submitAuth(event) {
        event.preventDefault();
        const email = $('auth-email').value.trim();
        const password = $('auth-password').value;
        const mode = state.authMode || 'login';
        const body = { email, password };
        if (mode === 'register') body.displayName = $('auth-name').value.trim();
        $('auth-submit').disabled = true;
        $('auth-error').textContent = '';
        try {
            const session = await request('/api/v1/auth/' + (mode === 'register' ? 'register' : 'login'), {
                method: 'POST', json: body
            });
            state.session = { token: session.accessToken, user: session.user };
            sessionStorage.setItem('waskel.session', JSON.stringify(state.session));
            showApp();
            await loadRepositories();
        } catch (error) {
            $('auth-error').textContent = error.message;
        } finally {
            $('auth-submit').disabled = false;
        }
    }

    /* ------------------------------------------------------------ repository */

    function setRepoStatus(text, cls) {
        const el = $('repo-status');
        el.textContent = text;
        el.className = 'repo-status' + (cls ? ' ' + cls : '');
    }

    function updateRepoPill() {
        $('repo-pill').textContent = state.repo
            ? state.repo.name + ' · ' + state.repo.status
            : 'No repository';
    }

    function renderRepoSelect() {
        const select = $('repo-select');
        select.innerHTML = '';
        if (!state.repos.length) {
            const opt = document.createElement('option');
            opt.textContent = 'No repositories';
            opt.value = '';
            select.appendChild(opt);
            return;
        }
        for (const repo of state.repos) {
            const opt = document.createElement('option');
            opt.value = repo.id;
            opt.textContent = repo.name + ' (' + repo.status.toLowerCase() + ')';
            select.appendChild(opt);
        }
        if (state.repo) select.value = state.repo.id;
    }

    function resetRepoState() {
        stopPolling();
        state.summary = null;
        state.cycles = null;
        state.arch = null;
        state.selectedNodeId = null;
        state.selectedGroupId = null;
        state.nodeCache.clear();
        state.detailCache.clear();
        state.flowRoot = null;
        state.flowPicker = false;
        state.pathTarget = null;
        state.pathsResult = null;
        state.affected = null;
        state.scenarios = [];
        state.scenario = null;
        state.versions = [];
        state.plans = [];
        state.report = null;
        state.runs = [];
        state.runBundle = null;
        state.certificate = null;
        state.execPlanId = null;
        state.execRunId = null;
        state.highlightNodeIds = new Set();
        state.hiddenKinds = new Set();
        state.scenarioNodeCache.clear();
        clearTimeout(state.execTimer);
        state.execTimer = null;
        state.inspectorHtml = '';
        state.view = 'ARCHITECTURE';
        syncViewChrome();
        $('scenario-list').innerHTML = '';
        $('version-list').innerHTML = '';
        $('plan-list').innerHTML = '';
        $('search-results').innerHTML = '';
        $('node-search').value = '';
        $('tab-scenario').disabled = true;
        $('tab-report').disabled = true;
        $('tab-execution').disabled = true;
        updateStats(null);
        showInspectorHtml('<div class="empty-panel"><h3>No node selected</h3>' +
            '<p>Click a node in the graph to inspect its file, line range, annotations, dependencies and evidence.</p></div>');
        setTab('inspector');
    }

    async function loadRepositories(preferredId) {
        const page = await request('/api/v1/repositories?page=0&size=50');
        state.repos = page.content || [];
        renderRepoSelect();
        if (!state.repos.length) {
            setRepoStatus('No repositories yet. Upload a Java/Spring ZIP to build an evidence graph.');
            renderEmptyGraph('Upload a Java or Spring Boot repository ZIP to build the architecture graph.');
            updateRepoPill();
            return;
        }
        const fallback = state.repos.find((r) => r.status === 'READY') || state.repos[0];
        await openRepository(preferredId || (state.repo && state.repo.id) || fallback.id);
    }

    async function openRepository(id) {
        state.repo = state.repos.find((r) => r.id === id) || null;
        if (!state.repo) return;
        $('repo-select').value = state.repo.id;
        updateRepoPill();
        resetRepoState();
        if (state.repo.status === 'PROCESSING') {
            setRepoStatus('Analyzing repository… ' + state.repo.fileCount + ' files stored so far.');
            renderEmptyGraph('Repository analysis in progress. The graph appears when parsing completes.');
            schedulePoll();
            return;
        }
        if (state.repo.status === 'FAILED') {
            setRepoStatus('Analysis failed' + (state.repo.errorCode ? ' (' + state.repo.errorCode + ')' : '') +
                '. Retry by uploading again.', 'error');
            renderEmptyGraph('Repository analysis failed. No graph is available.');
            return;
        }
        setRepoStatus('READY · ' + state.repo.fileCount + ' files (' + state.repo.javaFileCount +
            ' Java) · ' + state.repo.nodeCount + ' nodes · ' + state.repo.edgeCount + ' edges', 'ready');
        await loadRepoData();
    }

    function schedulePoll() {
        stopPolling();
        state.pollTimer = setTimeout(async () => {
            try {
                const repo = await request('/api/v1/repositories/' + state.repo.id);
                state.repo = repo;
                const index = state.repos.findIndex((r) => r.id === repo.id);
                if (index >= 0) state.repos[index] = repo;
                renderRepoSelect();
                updateRepoPill();
                if (repo.status === 'READY') {
                    await openRepository(repo.id);
                } else if (repo.status === 'FAILED') {
                    await openRepository(repo.id);
                } else {
                    setRepoStatus('Analyzing repository… ' + repo.fileCount + ' files stored so far.');
                    schedulePoll();
                }
            } catch (error) {
                setRepoStatus(error.message, 'error');
                schedulePoll();
            }
        }, 2500);
    }

    function stopPolling() {
        if (state.pollTimer) {
            clearTimeout(state.pollTimer);
            state.pollTimer = null;
        }
    }

    async function uploadRepository(file) {
        if (!file) return;
        const form = new FormData();
        form.append('file', file);
        $('upload-btn').disabled = true;
        try {
            const repo = await request('/api/v1/repositories', { method: 'POST', body: form });
            toast('Repository accepted. Parsing started.', true);
            state.repos = [repo].concat(state.repos.filter((r) => r.id !== repo.id));
            await openRepository(repo.id);
        } catch (error) {
            toast(error.message);
        } finally {
            $('upload-btn').disabled = false;
            $('upload-input').value = '';
        }
    }

    async function loadRepoData() {
        const rid = state.repo.id;
        try {
            const [summary, cycles, scenarios, versions, plans] = await Promise.all([
                request(repoPath('/graph/summary')),
                request(repoPath('/graph/cycles')),
                request(repoPath('/scenarios')),
                request(repoPath('/replay/versions')),
                request(repoPath('/replay/plans'))
            ]);
            if (!state.repo || state.repo.id !== rid) return;
            state.summary = summary;
            state.cycles = cycles;
            state.scenarios = scenarios || [];
            state.versions = versions || [];
            state.plans = plans || [];
            updateStats(summary, cycles);
            renderScenarios();
            renderVersions();
            renderPlans();
        } catch (error) {
            toast(error.message);
        }
        await renderView(true);
    }

    function updateStats(summary, cycles) {
        const byKind = (summary && summary.nodesByKind) || {};
        const typeCount = ['CLASS', 'INTERFACE', 'ENUM', 'RECORD', 'ANNOTATION']
            .reduce((total, kind) => total + (byKind[kind] || 0), 0);
        const methodCount = (byKind.METHOD || 0) + (byKind.CONSTRUCTOR || 0);
        const apiCount = byKind.API_ENDPOINT || 0;
        const cycleCount = cycles ? cycles.count : (state.cycles ? state.cycles.count : null);
        $('stat-nodes').textContent = summary ? summary.nodeCount : '-';
        $('stat-edges').textContent = summary ? summary.edgeCount : '-';
        $('stat-types').textContent = summary ? typeCount : '-';
        $('stat-methods').textContent = summary ? methodCount : '-';
        $('stat-tests').textContent = summary ? apiCount : '-';
        $('stat-cycles').textContent = cycleCount == null ? '-' : cycleCount;
    }

    /* --------------------------------------------------------------- graph */

    const svg = d3.select('#graph');
    const width = () => $('graph').clientWidth || 900;
    const height = () => $('graph').clientHeight || 600;

    function shade(hex, amount) {
        const value = parseInt(String(hex).replace('#', ''), 16);
        const channel = (shift) => Math.max(0, Math.min(255,
            ((value >> shift) & 255) + Math.round(255 * amount)));
        return '#' + [channel(16), channel(8), channel(0)]
            .map((part) => part.toString(16).padStart(2, '0')).join('');
    }

    function initGraph() {
        svg.selectAll('*').remove();
        const defs = svg.append('defs');

        const paint = defs.append('pattern')
            .attr('id', 'dot-grid')
            .attr('width', 26)
            .attr('height', 26)
            .attr('patternUnits', 'userSpaceOnUse');
        paint.append('circle').attr('cx', 1.2).attr('cy', 1.2).attr('r', 1.1).attr('fill', '#1d2632');

        Object.entries(KIND_COLORS).forEach(([kind, color]) => {
            const gradient = defs.append('radialGradient')
                .attr('id', 'nodefill-' + kind)
                .attr('cx', '35%')
                .attr('cy', '28%')
                .attr('r', '82%');
            gradient.append('stop').attr('offset', '0%').attr('stop-color', shade(color, 0.34));
            gradient.append('stop').attr('offset', '55%').attr('stop-color', color);
            gradient.append('stop').attr('offset', '100%').attr('stop-color', shade(color, -0.4));
        });

        const marker = (id, color) => defs.append('marker')
            .attr('id', id)
            .attr('viewBox', '0 -4 8 8')
            .attr('refX', 7)
            .attr('refY', 0)
            .attr('markerWidth', 6.5)
            .attr('markerHeight', 6.5)
            .attr('orient', 'auto')
            .append('path')
            .attr('d', 'M0,-3L7,0L0,3')
            .attr('fill', color);
        Object.entries(EDGE_COLORS).forEach(([kind, color]) => marker('arrow-' + kind, color));
        marker('arrow-default', '#4b5563');

        backdropRect = svg.append('rect')
            .attr('class', 'graph-backdrop')
            .attr('x', 0)
            .attr('y', 0)
            .attr('width', width())
            .attr('height', height())
            .attr('fill', 'url(#dot-grid)');

        rootGroup = svg.append('g');
        laneGroup = rootGroup.append('g').attr('class', 'lanes');
        linkGroup = rootGroup.append('g').attr('class', 'links');
        nodeGroup = rootGroup.append('g').attr('class', 'nodes');
        zoom = d3.zoom().scaleExtent([0.08, 5]).on('zoom', (event) => {
            rootGroup.attr('transform', event.transform);
            svg.classed('zoomed-out', event.transform.k < 0.55);
            if (event.sourceEvent) state.userAdjusted = true;
        });
        svg.call(zoom).on('dblclick.zoom', null);
        svg.call(zoom.transform, d3.zoomIdentity);
    }

    function renderEmptyGraph(message) {
        if (state.simulation) {
            state.simulation.stop();
            state.simulation = null;
        }
        state.graphNodes = [];
        state.graphRawLinks = [];
        state.adjacency = new Map();
        state.fitPending = false;
        clearTimeout(state.fitTimer);
        if (laneGroup) laneGroup.selectAll('*').remove();
        if (nodeGroup) nodeGroup.selectAll('*').remove();
        if (linkGroup) linkGroup.selectAll('*').remove();
        svg.classed('labels-all', false);
        $('legend').classList.add('hidden');
        const el = $('graph-empty');
        el.textContent = message;
        el.classList.remove('hidden');
    }

    function showBanner(html) {
        const el = $('view-banner');
        if (!html) {
            el.classList.add('hidden');
            return;
        }
        el.innerHTML = html;
        el.classList.remove('hidden');
    }

    function radiusFor(node) {
        if (node.focal) return 11;
        if (node.kind === 'PACKAGE') return Math.min(22, 9 + Math.sqrt(node.typeCount || 1) * 2.2);
        if (node.kind === 'FILE') return Math.min(18, 8 + Math.sqrt(node.typeCount || 1) * 1.8);
        if (node.kind === 'DATABASE_TABLE') return 8.5;
        if (node.kind === 'API_ENDPOINT') return 7.5;
        if (node.kind === 'METHOD' || node.kind === 'CONSTRUCTOR') return 4.5;
        if (node.kind === 'INTERFACE' || node.kind === 'ANNOTATION') return 7;
        if (node.kind === 'CLASS' || node.kind === 'ENUM' || node.kind === 'RECORD') {
            return Math.min(13, 6.5 + Math.sqrt(node.methodCount || 1) * 1.1);
        }
        return 6;
    }

    function nodeFill(kind) {
        return KIND_COLORS[kind] ? 'url(#nodefill-' + kind + ')' : '#8b97a8';
    }

    function isTestNode(node) {
        return node.testCount > 0 || Boolean(node.summary && node.summary.test);
    }

    function shortPackageNames(nodes) {
        const names = nodes.filter((node) => node.kind === 'PACKAGE' && node.name).map((node) => node.name);
        if (new Set(names).size < 2) return;
        let prefix = names[0];
        names.forEach((name) => {
            while (prefix && !name.startsWith(prefix)) prefix = prefix.slice(0, -1);
        });
        const cut = prefix.lastIndexOf('.');
        if (cut <= 0) return;
        const common = prefix.slice(0, cut + 1);
        nodes.forEach((node) => {
            if (node.kind !== 'PACKAGE' || !node.name || !node.name.startsWith(common)) return;
            const short = node.name.slice(common.length);
            if (short) node.short = short;
        });
    }

    function displayName(node) {
        return node.short || node.name;
    }

    function linkPath(link) {
        const source = link.source;
        const target = link.target;
        if (!source || !target || ![source.x, source.y, target.x, target.y].every(Number.isFinite)) {
            return '';
        }
        const dx = target.x - source.x;
        const dy = target.y - source.y;
        const distance = Math.hypot(dx, dy) || 1;
        const ux = dx / distance;
        const uy = dy / distance;
        const x1 = source.x + ux * ((source.r || 6) + 1);
        const y1 = source.y + uy * ((source.r || 6) + 1);
        const x2 = target.x - ux * ((target.r || 6) + 6);
        const y2 = target.y - uy * ((target.r || 6) + 6);
        const bend = Math.min(34, distance * 0.16) * (link.bend || 1);
        const mx = (x1 + x2) / 2 - uy * bend;
        const my = (y1 + y2) / 2 + ux * bend;
        return 'M' + x1 + ',' + y1 + ' Q' + mx + ',' + my + ' ' + x2 + ',' + y2;
    }

    function setGraph(nodes, links, options = {}) {
        state.graphNodes = nodes;
        state.graphRawLinks = links;
        const el = $('graph-empty');
        if (!nodes.length) {
            renderEmptyGraph(options.emptyText || 'No graph nodes for this view.');
            showBanner(options.banner || '');
            return;
        }
        el.classList.add('hidden');
        showBanner(options.banner || '');
        if (state.simulation) state.simulation.stop();
        clearTimeout(state.fitTimer);
        state.fitPending = options.fit !== false;
        state.userAdjusted = false;
        if (laneGroup) laneGroup.selectAll('*').remove();

        const nodeMap = new Map(nodes.map((node) => [String(node.id), node]));
        const drawLinks = links
            .filter((link) => nodeMap.has(String(link.source)) && nodeMap.has(String(link.target)))
            .map((link) => {
                const copy = Object.assign({}, link);
                copy.bend = String(link.source) < String(link.target) ? 1 : -1;
                return copy;
            });

        const adjacency = new Map();
        const degree = new Map();
        const connect = (from, to) => {
            const key = String(from);
            if (!adjacency.has(key)) adjacency.set(key, new Set());
            adjacency.get(key).add(String(to));
            degree.set(key, (degree.get(key) || 0) + 1);
        };
        drawLinks.forEach((link) => {
            connect(link.source, link.target);
            connect(link.target, link.source);
        });
        state.adjacency = adjacency;

        nodes.forEach((node) => {
            const bump = node.focal ? 0 : Math.min(4, Math.sqrt(degree.get(String(node.id)) || 0) * 0.8);
            node.r = (node.r || radiusFor(node)) + bump;
            node.label = null;
        });
        svg.classed('labels-all', false);
        shortPackageNames(nodes);

        const nodeSel = nodeGroup.selectAll('g.node')
            .data(nodes, (d) => d.id)
            .join((enter) => {
                const g = enter.append('g').attr('class', 'node');
                g.append('circle').attr('class', 'node-halo');
                g.append('circle').attr('class', 'node-dot');
                g.append('circle').attr('class', 'node-ring');
                g.append('text').attr('class', 'node-label');
                return g;
            })
            .attr('data-kind', (d) => d.kind)
            .style('--nc', (d) => KIND_COLORS[d.kind] || '#8b97a8');

        nodeSel.select('.node-halo')
            .attr('r', (d) => d.r + 4.5)
            .attr('fill', (d) => KIND_COLORS[d.kind] || '#8b97a8');
        nodeSel.select('.node-dot')
            .attr('r', (d) => d.r)
            .attr('fill', (d) => nodeFill(d.kind))
            .attr('stroke', (d) => shade(KIND_COLORS[d.kind] || '#8b97a8', -0.45))
            .attr('stroke-width', 1.2);
        nodeSel.select('.node-ring')
            .attr('r', (d) => d.r + 3.4)
            .attr('fill', 'none')
            .attr('stroke', 'rgba(74, 222, 128, 0.75)')
            .attr('stroke-width', 1.1)
            .attr('stroke-dasharray', '2 3')
            .style('display', (d) => (isTestNode(d) ? null : 'none'));
        nodeSel.select('.node-label')
            .text((d) => truncate(displayName(d), nodes.length > 220 ? 12 : 24))
            .attr('x', (d) => d.r + 5)
            .attr('y', 3);
        nodeSel.selectAll('title').remove();
        nodeSel.append('title').text((d) => {
            const where = d.filePath ? d.filePath + (d.startLine ? ':' + d.startLine : '') : '';
            return d.name + (d.qualifiedName && d.qualifiedName !== d.name ? '\n' + d.qualifiedName : '') +
                (where ? '\n' + where : '');
        });
        nodeSel.on('click', (event, d) => {
            if (event.defaultPrevented) return;
            handleNodeClick(d);
        });
        nodeSel.on('mouseenter', (event, d) => emphasizeNode(d.id));
        nodeSel.on('mouseleave', clearEmphasis);
        nodeSel.call(d3.drag()
            .on('start', (event, d) => {
                if (!event.active) state.simulation.alphaTarget(0.25).restart();
                d.fx = d.x;
                d.fy = d.y;
            })
            .on('drag', (event, d) => {
                d.fx = event.x;
                d.fy = event.y;
            })
            .on('end', (event, d) => {
                if (!event.active) state.simulation.alphaTarget(0);
                if (!options.pinNodes) {
                    d.fx = null;
                    d.fy = null;
                }
            }));

        const linkSel = linkGroup.selectAll('path.link')
            .data(drawLinks, (d) => d.id || (d.source + '|' + d.target + '|' + d.kind))
            .join('path')
            .attr('class', (d) => 'link' + (d.weak ? ' weak' : ''))
            .attr('fill', 'none')
            .attr('stroke', (d) => EDGE_COLORS[d.kind] || '#4b5563')
            .attr('stroke-width', (d) => 0.9 + Math.min(2.4, Math.sqrt(d.weight || 1) * 0.85))
            .attr('stroke-opacity', (d) => (d.weak ? 0.22 : 0.5))
            .attr('marker-end', (d) => 'url(#arrow-' + (EDGE_COLORS[d.kind] ? d.kind : 'default') + ')');
        linkSel.selectAll('title').remove();
        linkSel.append('title').text((d) => {
            const evidence = d.evidence ? '\n' + d.evidence : '';
            const where = d.filePath ? '\n' + d.filePath + (d.lineNumber ? ':' + d.lineNumber : '') : '';
            const resolution = d.resolution ? ' · ' + d.resolution : '';
            return d.kind + (d.weight ? ' ×' + d.weight : '') + resolution + where + evidence;
        });

        const charge = nodes.length > 260 ? -60 : -210;
        const distance = options.linkDistance || (state.view === 'ARCHITECTURE' ? 95 : 78);
        const layered = !options.freeform &&
            (state.view === 'CALLS' || state.view === 'IMPACT');
        if (layered) layoutLayered(nodes);
        state.simulation = d3.forceSimulation(nodes)
            .force('link', d3.forceLink(drawLinks).id((d) => d.id)
                .distance(distance)
                .strength(drawLinks.length > 900 ? 0.2 : 0.45))
            .force('charge', d3.forceManyBody().strength(charge).distanceMax(560))
            .force('collide', d3.forceCollide().radius((d) => d.r + 9))
            .force('x', d3.forceX(width() / 2).strength(0.05))
            .force('y', d3.forceY(height() / 2).strength(0.06))
            .alphaDecay(0.05);
        state.simulation.on('tick', () => {
            linkSel.attr('d', linkPath);
            nodeSel.attr('transform', (d) => 'translate(' + d.x + ',' + d.y + ')');
        });
        state.simulation.on('end', () => {
            layoutLabels();
            if (state.fitPending) {
                state.fitPending = false;
                fitGraph(true);
            }
        });
        linkSel.attr('d', linkPath);
        nodeSel.attr('transform', (d) => 'translate(' + d.x + ',' + d.y + ')');
        applySelectionState();
        applyKindFilter();
        renderLegend(nodes);
        if (layered) {
            state.fitPending = false;
            layoutLabels();
            fitGraph(true);
        } else if (state.fitPending) {
            state.fitTimer = setTimeout(() => {
                if (!state.fitPending) return;
                state.fitPending = false;
                layoutLabels();
                fitGraph(true);
            }, 2400);
        }
    }

    function cardLinkPath(link) {
        const source = link.source;
        const target = link.target;
        if (!source || !target) return '';
        const sy = source.y + source.h / 2;
        const ty = target.y + target.h / 2;
        if (Math.abs(source.x - target.x) < 12) {
            const forward = ty >= sy;
            const sx = source.x + source.w / 2;
            const tx = target.x + target.w / 2;
            const startY = forward ? source.y + source.h : source.y;
            const endY = forward ? target.y : target.y + target.h;
            const bend = Math.max(28, Math.abs(endY - startY) * 0.42);
            return 'M' + sx + ',' + startY + ' C' + sx + ',' + (startY + (forward ? bend : -bend)) +
                ' ' + tx + ',' + (endY - (forward ? bend : -bend)) + ' ' + tx + ',' + endY;
        }
        const forward = target.x > source.x;
        const sx = forward ? source.x + source.w : source.x;
        const tx = forward ? target.x : target.x + target.w;
        const bend = Math.max(38, Math.abs(tx - sx) * 0.46);
        return 'M' + sx + ',' + sy + ' C' + (sx + (forward ? bend : -bend)) + ',' + sy +
            ' ' + (tx - (forward ? bend : -bend)) + ',' + ty + ' ' + tx + ',' + ty;
    }

    function setCardGraph(nodes, links, options = {}) {
        state.graphNodes = nodes;
        state.graphRawLinks = links;
        const empty = $('graph-empty');
        if (!nodes.length) {
            renderEmptyGraph(options.emptyText || 'No nodes for this view.');
            showBanner(options.banner || '');
            return;
        }
        empty.classList.add('hidden');
        showBanner(options.banner || '');
        if (state.simulation) state.simulation.stop();
        state.simulation = null;
        clearTimeout(state.fitTimer);
        state.fitPending = false;
        state.userAdjusted = false;
        svg.classed('labels-all', false);

        const nodeMap = new Map(nodes.map((node) => [String(node.id), node]));
        const drawLinks = links
            .filter((link) => nodeMap.has(String(link.source)) && nodeMap.has(String(link.target)))
            .map((link) => Object.assign({}, link, {
                source: nodeMap.get(String(link.source)),
                target: nodeMap.get(String(link.target))
            }));
        const adjacency = new Map();
        const connect = (from, to) => {
            const key = String(from);
            if (!adjacency.has(key)) adjacency.set(key, new Set());
            adjacency.get(key).add(String(to));
        };
        drawLinks.forEach((link) => {
            connect(link.source.id, link.target.id);
            connect(link.target.id, link.source.id);
        });
        nodes.forEach((node) => {
            if (node.parentId) connect(node.parentId, node.id);
        });
        state.adjacency = adjacency;

        laneGroup.selectAll('*').remove();
        linkGroup.selectAll('*').remove();
        nodeGroup.selectAll('*').remove();

        const lanes = options.lanes || [];
        laneGroup.selectAll('g.flow-lane').data(lanes, (d) => d.name).join('g')
            .attr('class', 'flow-lane')
            .style('--lc', (d) => d.color)
            .attr('transform', (d) => 'translate(' + d.x + ',' + d.y + ')')
            .call((group) => {
                group.append('rect').attr('class', 'flow-lane-bg')
                    .attr('width', (d) => d.w).attr('height', (d) => d.h).attr('rx', 10);
                group.append('text').attr('class', 'flow-lane-title')
                    .attr('x', 13).attr('y', 23).text((d) => d.name);
                group.append('text').attr('class', 'flow-lane-count')
                    .attr('x', 13).attr('y', 39).text((d) => d.count + (d.count === 1 ? ' node' : ' nodes'));
            });

        const linkSel = linkGroup.selectAll('path.link').data(drawLinks, (d) => d.id).join('path')
            .attr('class', (d) => 'link card-link' + (d.weak ? ' weak' : ''))
            .attr('fill', 'none')
            .attr('stroke', (d) => EDGE_COLORS[d.kind] || '#4b5563')
            .attr('stroke-width', (d) => 1.15 + Math.min(1.8, Math.sqrt(d.weight || 1) * 0.45))
            .attr('stroke-opacity', 0.62)
            .attr('marker-end', (d) => 'url(#arrow-' + (EDGE_COLORS[d.kind] ? d.kind : 'default') + ')')
            .attr('d', cardLinkPath);
        linkSel.append('title').text((d) => {
            const where = d.filePath ? '\n' + d.filePath + (d.lineNumber ? ':' + d.lineNumber : '') : '';
            return d.kind + (d.weight ? ' ×' + d.weight : '') +
                (d.resolution ? ' · ' + d.resolution : '') + where +
                (d.evidence ? '\n' + d.evidence : '');
        });

        const nodeSel = nodeGroup.selectAll('g.node').data(nodes, (d) => d.id).join((enter) => {
            const group = enter.append('g').attr('class', (d) =>
                'node card-node card-type-' + (d.cardType || 'flow'));
            group.append('rect').attr('class', 'card-shell');
            group.append('rect').attr('class', 'card-accent');
            group.append('text').attr('class', 'card-kind');
            group.append('text').attr('class', 'card-title');
            group.append('text').attr('class', 'card-subtitle');
            group.append('text').attr('class', 'card-source');
            group.append('text').attr('class', 'card-badge');
            group.append('title');
            return group;
        })
            .attr('data-kind', (d) => d.kind)
            .style('--nc', (d) => KIND_COLORS[d.kind] || '#8b97a8')
            .attr('transform', (d) => 'translate(' + d.x + ',' + d.y + ')');

        nodeSel.select('.card-shell')
            .attr('x', 0).attr('y', 0)
            .attr('width', (d) => d.w).attr('height', (d) => d.h)
            .attr('rx', (d) => d.cardType === 'package' ? 12 : 9);
        nodeSel.select('.card-accent')
            .attr('x', 0).attr('y', 0).attr('width', 4)
            .attr('height', (d) => d.h).attr('rx', 3)
            .attr('fill', (d) => KIND_COLORS[d.kind] || '#8b97a8');
        nodeSel.select('.card-kind')
            .attr('x', 14).attr('y', (d) => d.h <= 84 ? 15 : 18)
            .text((d) => KIND_LABELS[d.kind] || d.kind);
        nodeSel.select('.card-title')
            .attr('x', 14).attr('y', (d) => d.h <= 84 ? 37 : 44)
            .text((d) => truncate(d.cardTitle || displayName(d), d.cardType === 'package' ? 40 : 31));
        nodeSel.select('.card-subtitle')
            .attr('x', 14).attr('y', (d) => d.h <= 84 ? 54 : 64)
            .text((d) => truncate(d.cardSubtitle || d.signature || d.qualifiedName || '', 42));
        nodeSel.select('.card-source')
            .attr('x', 14).attr('y', (d) => d.h - 11)
            .text((d) => truncate(d.cardSource || (d.filePath ? d.filePath +
                (d.startLine ? ':' + d.startLine : '') : ''), 43));
        nodeSel.select('.card-source').style('display', (d) =>
            d.cardSource || d.filePath ? null : 'none');
        nodeSel.select('.card-badge')
            .attr('x', (d) => d.w - 12)
            .attr('y', (d) => d.h <= 84 ? 15 : 18)
            .attr('text-anchor', 'end')
            .text((d) => d.badge || '')
            .style('display', (d) => d.badge ? null : 'none');
        nodeSel.select('title').text((d) => (d.qualifiedName ? d.qualifiedName + '\n' : '') +
            (d.filePath ? d.filePath + (d.startLine ? ':' + d.startLine : '') : ''));
        nodeSel.on('click', (event, d) => {
            if (event.defaultPrevented) return;
            handleNodeClick(d);
        });
        nodeSel.on('mouseenter', (event, d) => emphasizeNode(d.id));
        nodeSel.on('mouseleave', clearEmphasis);

        applySelectionState();
        applyKindFilter();
        renderLegend(nodes);
        fitGraph(true);
    }

    function flowStageIndex(node, incoming, outgoing, entityTypes) {
        const summary = node.summary || node;
        const text = [summary.qualifiedName, summary.name, summary.signature].filter(Boolean).join(' ');
        if (summary.kind === 'API_ENDPOINT') return 0;
        if (summary.kind === 'DATABASE_TABLE') return 7;
        if (/Validat|Constraint/.test(text)) return 2;
        if (/Controller/.test(text)) return 1;
        if (/Policy|DailyLimit/.test(text)) return 4;
        if (/Repository|Dao|Store/.test(text)) return 5;
        if (/Service/.test(text)) return 3;
        if ((outgoing.get(String(node.id)) || []).some((edge) => edge.kind === 'MAPS_TO_TABLE')) return 6;
        if ((summary.kind === 'METHOD' || summary.kind === 'CONSTRUCTOR') && summary.qualifiedName) {
            const parts = summary.qualifiedName.split('.');
            if (entityTypes.has(parts[parts.length - 2])) return 6;
        }
        if ((incoming.get(String(node.id)) || []).some((edge) => edge.kind === 'HANDLED_BY')) return 1;
        if ((incoming.get(String(node.id)) || []).some((edge) => edge.kind === 'ACCESSES_ENTITY')) return 5;
        if ((outgoing.get(String(node.id)) || []).some((edge) => edge.kind === 'ACCESSES_ENTITY')) return 3;
        return 8;
    }

    function layoutFlowCards(nodes, links) {
        const incoming = new Map();
        const outgoing = new Map();
        const record = (map, key, edge) => {
            const id = String(key);
            if (!map.has(id)) map.set(id, []);
            map.get(id).push(edge);
        };
        links.forEach((edge) => {
            record(outgoing, edge.source, edge);
            record(incoming, edge.target, edge);
        });
        const groups = new Map();
        const entityTypes = new Set(nodes
            .filter((node) => (outgoing.get(String(node.id)) || []).some((edge) => edge.kind === 'MAPS_TO_TABLE'))
            .map((node) => node.name));
        nodes.forEach((node) => {
            node.stageIndex = flowStageIndex(node, incoming, outgoing, entityTypes);
            node.stage = FLOW_STAGES[node.stageIndex].name;
            if (!groups.has(node.stageIndex)) groups.set(node.stageIndex, []);
            groups.get(node.stageIndex).push(node);
        });
        const cardW = 232;
        const cardH = 112;
        const lanes = [];
        [...groups.keys()].sort((a, b) => a - b).forEach((stageIndex, column) => {
            const stage = FLOW_STAGES[stageIndex];
            const entries = groups.get(stageIndex).slice().sort((a, b) =>
                (a.depth || 0) - (b.depth || 0) || String(a.name).localeCompare(String(b.name)));
            const laneX = 24 + column * 264;
            const laneY = 58;
            lanes.push({
                name: stage.name, color: stage.color, x: laneX, y: laneY,
                w: cardW + 24, h: Math.max(76, 50 + entries.length * (cardH + 14)), count: entries.length
            });
            entries.forEach((node, row) => {
                node.x = laneX + 12;
                node.y = laneY + 30 + row * (cardH + 14);
                node.w = cardW;
                node.h = cardH;
                node.cardType = 'flow';
                node.cardTitle = node.name;
                node.cardSubtitle = node.signature || node.qualifiedName;
                node.cardSource = node.filePath ? node.filePath + (node.startLine ? ':' + node.startLine : '') : '';
                node.badge = Number.isFinite(node.depth) ? 'depth ' + node.depth : '';
            });
        });
        return lanes;
    }

    function layoutPickerCards(nodes) {
        const cardW = 228;
        const cardH = 104;
        const columns = Math.max(1, Math.min(4, Math.floor((width() - 48) / (cardW + 18))));
        nodes.forEach((node, index) => {
            node.x = 24 + (index % columns) * (cardW + 18);
            node.y = 72 + Math.floor(index / columns) * (cardH + 16);
            node.w = cardW;
            node.h = cardH;
            node.cardType = 'picker';
            node.cardTitle = node.name;
            node.cardSubtitle = node.qualifiedName || node.signature;
            node.cardSource = node.filePath ? node.filePath + (node.startLine ? ':' + node.startLine : '') : '';
            node.badge = node.summary && node.summary.httpMethod ? node.summary.httpMethod : '';
        });
    }

    function layoutLayered(nodes) {
        const groups = new Map();
        nodes.forEach((node) => {
            const depth = Number.isFinite(node.depth) ? node.depth : 0;
            if (!groups.has(depth)) groups.set(depth, []);
            groups.get(depth).push(node);
        });
        const depths = [...groups.keys()].sort((a, b) => a - b);
        const vertical = state.view === 'FLOW';
        const gap = 30;
        depths.forEach((depth, column) => {
            const entries = groups.get(depth).slice().sort((a, b) =>
                (b.r - a.r) || String(a.name).localeCompare(String(b.name)));
            const span = entries.reduce((sum, node) => sum + node.r * 2 + gap, 0);
            let offset = (vertical ? width() : height()) / 2 - span / 2;
            const step = vertical
                ? (depths.length > 1 ? Math.min(140, 680 / (depths.length - 1)) : 0)
                : (depths.length > 1 ? Math.min(210, 780 / (depths.length - 1)) : 0);
            entries.forEach((node) => {
                if (vertical) {
                    node.fx = offset + node.r;
                    node.fy = 70 + column * step;
                } else {
                    node.fx = 120 + column * step;
                    node.fy = offset + node.r;
                }
                offset += node.r * 2 + gap;
            });
        });
    }

    function layoutLabels() {
        if (!nodeGroup) return;
        const nodes = state.graphNodes;
        if (!nodes.length || nodes.length > 240) {
            svg.classed('labels-all', false);
            nodeGroup.selectAll('text.node-label').classed('label-off', true);
            return;
        }
        const placed = [];
        const hits = (a, b) => a.x < b.x + b.w && a.x + a.w > b.x && a.y < b.y + b.h && a.y + a.h > b.y;
        const dots = nodes.map((n) => ({
            x: n.x - n.r - 3, y: n.y - n.r - 3, w: (n.r + 3) * 2, h: (n.r + 3) * 2
        }));
        const keep = new Set();
        nodes.slice().sort((a, b) => b.r - a.r).forEach((n) => {
            const label = truncate(displayName(n), nodes.length > 220 ? 12 : 24);
            const w = Math.min(190, label.length * 5.9 + 4);
            const h = 12;
            const spots = [
                { x: n.x + n.r + 5, y: n.y - h / 2 },
                { x: n.x - n.r - 5 - w, y: n.y - h / 2 },
                { x: n.x - w / 2, y: n.y - n.r - 17 },
                { x: n.x - w / 2, y: n.y + n.r + 5 }
            ];
            const spot = spots.find((box) => {
                const full = { x: box.x, y: box.y, w, h };
                return !placed.some((other) => hits(full, other)) &&
                    !dots.some((dot) => hits(full, dot));
            });
            if (!spot) return;
            placed.push({ x: spot.x, y: spot.y, w, h });
            keep.add(String(n.id));
            n.label = spot;
        });
        nodeGroup.selectAll('g.node').each(function (d) {
            const label = d.label && keep.has(String(d.id)) ? d.label : null;
            d3.select(this).select('text.node-label')
                .attr('x', label ? label.x - d.x : d.r + 5)
                .attr('y', label ? (label.y - d.y) + 9.5 : 3)
                .classed('label-off', !label);
        });
        svg.classed('labels-all', true);
    }

    function fitGraph(auto) {
        if (!state.graphNodes.length || !nodeGroup || !nodeGroup.node()) return;
        if (auto && state.userAdjusted) return;
        const box = nodeGroup.node().getBBox();
        if (!box.width || !box.height) return;
        const pad = 30;
        const w = width();
        const h = height();
        const scale = Math.max(0.08, Math.min(2.2,
            0.94 * Math.min(w / (box.width + pad * 2), h / (box.height + pad * 2))));
        const tx = w / 2 - scale * (box.x + box.width / 2);
        const ty = h / 2 - scale * (box.y + box.height / 2);
        svg.transition().duration(320).call(zoom.transform,
            d3.zoomIdentity.translate(tx, ty).scale(scale));
    }

    function neighborsOf(id) {
        return state.adjacency.get(String(id)) || new Set();
    }

    function emphasizeNode(id) {
        if (!nodeGroup) return;
        const key = String(id);
        const neighbors = neighborsOf(key);
        nodeGroup.selectAll('g.node')
            .classed('focus', (d) => String(d.id) === key)
            .classed('neighbor', (d) => neighbors.has(String(d.id)))
            .classed('dim', (d) => String(d.id) !== key && !neighbors.has(String(d.id)));
        linkGroup.selectAll('path.link')
            .classed('active', (d) => String(d.source.id) === key || String(d.target.id) === key)
            .classed('dim', (d) => String(d.source.id) !== key && String(d.target.id) !== key);
    }

    function clearEmphasis() {
        if (!nodeGroup) return;
        nodeGroup.selectAll('g.node')
            .classed('focus', false)
            .classed('neighbor', false)
            .classed('dim', false);
        linkGroup.selectAll('path.link')
            .classed('active', false)
            .classed('dim', false);
        applySelectionState();
    }

    function applySelectionState() {
        if (!nodeGroup) return;
        const selected = state.selectedNodeId == null ? null : String(state.selectedNodeId);
        const neighbors = selected ? neighborsOf(selected) : new Set();
        const isHit = (d) => state.highlightNodeIds.has(String(d.nodeId || d.id));
        nodeGroup.selectAll('g.node')
            .classed('selected', (d) => selected !== null &&
                (String(d.id) === selected || (d.nodeId != null && String(d.nodeId) === selected)))
            .classed('hit', isHit)
            .classed('near', (d) => selected !== null && neighbors.has(String(d.id)))
            .classed('far', (d) => selected !== null && String(d.id) !== selected &&
                !neighbors.has(String(d.id)) && !isHit(d));
        linkGroup.selectAll('path.link')
            .classed('selected-link', (d) => selected !== null &&
                (String(d.source.id) === selected || String(d.target.id) === selected));
    }

    function renderLegend(nodes) {
        const el = $('legend');
        const counts = new Map();
        let hasTests = false;
        nodes.forEach((node) => {
            counts.set(node.kind, (counts.get(node.kind) || 0) + 1);
            if (isTestNode(node)) hasTests = true;
        });
        if (!counts.size) {
            el.classList.add('hidden');
            return;
        }
        const items = Array.from(counts.entries())
            .sort((a, b) => b[1] - a[1] || String(a[0]).localeCompare(String(b[0])))
            .map(([kind, count]) =>
                '<button type="button" class="legend-item' + (state.hiddenKinds.has(kind) ? ' off' : '') +
                '" data-kind="' + esc(kind) + '" title="Toggle ' + esc(KIND_LABELS[kind] || kind) + '">' +
                '<i style="background:' + (KIND_COLORS[kind] || '#8b97a8') + '"></i>' +
                esc(KIND_LABELS[kind] || kind) + '<b>' + count + '</b></button>')
            .join('');
        el.innerHTML = items +
            (hasTests ? '<span class="legend-note"><i class="ring"></i>Test type</span>' : '');
        el.classList.remove('hidden');
        el.querySelectorAll('.legend-item').forEach((button) => {
            button.addEventListener('click', () => {
                const kind = button.dataset.kind;
                if (state.hiddenKinds.has(kind)) state.hiddenKinds.delete(kind);
                else state.hiddenKinds.add(kind);
                button.classList.toggle('off', state.hiddenKinds.has(kind));
                applyKindFilter();
            });
        });
    }

    function applyKindFilter() {
        if (!nodeGroup) return;
        nodeGroup.selectAll('g.node').classed('kind-off', (d) => state.hiddenKinds.has(d.kind));
        linkGroup.selectAll('path.link').classed('kind-off', (d) =>
            state.hiddenKinds.has(d.source.kind) || state.hiddenKinds.has(d.target.kind));
    }

    function updateSelectionClass() {
        applySelectionState();
    }

    function handleNodeClick(d) {
        if (state.view === 'FLOW' && state.flowPicker) {
            safe(renderFlow(d.summary || d));
            return;
        }
        if (d.group) {
            selectGroup(d.arch);
            return;
        }
        if (d.nodeId) {
            safe(selectNode(d.nodeId, d.summary));
        }
    }

    /* --------------------------------------------------------------- views */

    function syncViewChrome() {
        document.querySelectorAll('#view-tabs button').forEach((btn) => {
            btn.classList.toggle('active', btn.dataset.view === state.view);
        });
        $('group-select').style.display = state.view === 'ARCHITECTURE' ? '' : 'none';
        $('depth-select').style.display =
            (state.view === 'CALLS' || state.view === 'IMPACT' || state.view === 'FLOW') ? '' : 'none';    }

    function setView(view) {
        state.view = view;
        syncViewChrome();
        return renderView(true);
    }

    async function renderView(fit) {
        if (!state.repo || state.repo.status !== 'READY') {
            renderEmptyGraph('Repository graph is not ready.');
            return;
        }
        if (state.view === 'ARCHITECTURE') return renderArchitecture(fit);
        if (state.view === 'SERVICE_MAP') return renderServiceMap();
        if (state.view === 'CALLS') return renderTraversal('CALLS');
        if (state.view === 'IMPACT') return renderTraversal('IMPACT');
        if (state.view === 'FLOW') {
            if (state.flowRoot) return renderFlow(state.flowRoot);
            return renderFlowPicker();
        }
        return null;
    }

    async function renderArchitecture(fit) {
        let arch;
        try {
            arch = await request(repoPath('/graph/architecture?groupBy=' + state.groupBy));
        } catch (error) {
            renderEmptyGraph(error.message);
            return;
        }
        state.arch = arch;
        if (arch.nodeCount === 0) {
            renderEmptyGraph('This repository produced no architecture nodes. Check that it contains Java sources.');
            return;
        }
        const nodes = arch.nodes.map((node) => ({
            id: node.id,
            nodeId: node.nodeId,
            kind: node.kind,
            name: node.name,
            qualifiedName: node.qualifiedName,
            filePath: node.filePath,
            startLine: node.startLine,
            typeCount: node.typeCount,
            methodCount: node.methodCount,
            testCount: node.testCount,
            arch: node,
            group: !node.nodeId,
            r: 0
        }));
        nodes.forEach((node) => { node.r = radiusFor(node); });

        let edges = arch.edges.map((edge) => ({
            id: edge.sourceId + '|' + edge.targetId + '|' + edge.kind,
            source: edge.sourceId,
            target: edge.targetId,
            kind: edge.kind,
            weight: edge.weight,
            filePath: edge.filePath,
            lineNumber: edge.lineNumber,
            evidence: edge.evidence
        }));

        let note = '';
        if (nodes.length > 650) {
            const degree = new Map();
            const bump = (id) => degree.set(id, (degree.get(id) || 0) + 1);
            edges.forEach((edge) => { bump(edge.source); bump(edge.target); });
            nodes.sort((a, b) => (degree.get(b.id) || 0) - (degree.get(a.id) || 0) || a.name.localeCompare(b.name));
            const kept = nodes.slice(0, 650);
            const keptIds = new Set(kept.map((node) => node.id));
            edges = edges.filter((edge) => keptIds.has(edge.source) && keptIds.has(edge.target));
            nodes.length = 0;
            nodes.push.apply(nodes, kept);
            note = ' · showing the 650 highest-degree nodes of ' + arch.nodeCount;
            edges.forEach((edge) => { edge.weak = true; });
        }

        const label = state.groupBy === 'TYPE'
            ? 'type architecture'
            : state.groupBy === 'PACKAGE' ? 'package architecture' : 'file architecture';
        setGraph(nodes, edges, {
            fit: fit !== false,
            banner: '<strong>' + esc(label) + '</strong> · ' + arch.nodeCount + ' nodes · ' +
                arch.edgeCount + ' edges' + esc(note)
        });
    }

    async function renderServiceMap() {
        try {
            const [packages, types] = await Promise.all([
                request(repoPath('/graph/architecture?groupBy=PACKAGE')),
                request(repoPath('/graph/architecture?groupBy=TYPE'))
            ]);
            state.arch = types;
            if (!types.nodes || !types.nodes.length) {
                renderEmptyGraph('This repository produced no type nodes for a service map.');
                return;
            }
            const packageNodes = [];
            const packageByName = new Map();
            (packages.nodes || []).forEach((item) => {
                const node = {
                    id: item.id,
                    kind: 'PACKAGE',
                    name: item.name,
                    qualifiedName: item.qualifiedName,
                    filePath: item.filePath,
                    typeCount: 0,
                    methodCount: 0,
                    testCount: 0,
                    arch: item,
                    group: true,
                    members: []
                };
                packageNodes.push(node);
                packageByName.set(item.name, node);
            });
            const typeNodes = [];
            (types.nodes || []).forEach((item) => {
                const packageName = item.packageName || '(default)';
                let parent = packageByName.get(packageName);
                if (!parent) {
                    parent = {
                        id: 'package:' + packageName,
                        kind: 'PACKAGE',
                        name: packageName,
                        qualifiedName: packageName,
                        typeCount: 0,
                        methodCount: 0,
                        testCount: 0,
                        group: true,
                        members: [],
                        synthetic: true
                    };
                    packageByName.set(packageName, parent);
                    packageNodes.push(parent);
                }
                const node = {
                    id: item.id,
                    nodeId: item.nodeId || item.id,
                    kind: item.kind,
                    name: item.name,
                    qualifiedName: item.qualifiedName,
                    filePath: item.filePath,
                    startLine: item.startLine,
                    methodCount: item.methodCount,
                    testCount: item.testCount,
                    parentId: parent.id,
                    cardType: 'type',
                    cardTitle: item.name,
                    cardSubtitle: item.methodCount + (item.methodCount === 1 ? ' method' : ' methods'),
                    badge: item.testCount > 0 ? 'test' : ''
                };
                parent.members.push(node);
                parent.typeCount += 1;
                parent.methodCount += item.methodCount;
                parent.testCount += item.testCount;
                typeNodes.push(node);
            });

            const packageW = 332;
            const typeW = 308;
            const typeH = 72;
            const columns = Math.max(1, Math.min(4, Math.floor((width() - 40) / (packageW + 24))));
            const columnHeights = Array(columns).fill(24);
            packageNodes.sort((a, b) => a.name.localeCompare(b.name));
            packageNodes.forEach((node) => {
                node.members.sort((a, b) => a.name.localeCompare(b.name));
                node.h = Math.max(88, 58 + node.members.length * (typeH + 8) + 12);
                let column = 0;
                for (let index = 1; index < columns; index++) {
                    if (columnHeights[index] < columnHeights[column]) column = index;
                }
                node.x = 24 + column * (packageW + 24);
                node.y = columnHeights[column];
                node.w = packageW;
                node.cardType = 'package';
                node.cardTitle = node.name;
                node.cardSubtitle = node.typeCount + ' types · ' + node.methodCount + ' methods';
                node.badge = node.testCount > 0 ? node.testCount + ' tests' : '';
                node.members.forEach((member, index) => {
                    member.x = node.x + 12;
                    member.y = node.y + 58 + index * (typeH + 8);
                    member.w = typeW;
                    member.h = typeH;
                });
                columnHeights[column] = node.y + node.h + 24;
            });

            const links = (packages.edges || []).map((edge) => ({
                id: edge.sourceId + '|' + edge.targetId + '|' + edge.kind,
                source: edge.sourceId,
                target: edge.targetId,
                kind: edge.kind,
                weight: edge.weight,
                filePath: edge.filePath,
                lineNumber: edge.lineNumber,
                evidence: edge.evidence
            }));
            setCardGraph(packageNodes.concat(typeNodes), links, {
                fit: true,
                banner: '<strong>Service map</strong> · ' + packageNodes.length + ' packages · ' +
                    typeNodes.length + ' types · ' + links.length + ' cross-package dependencies'
            });
        } catch (error) {
            renderEmptyGraph(error.message);
        }
    }

    async function nodeSummary(nodeId) {
        if (state.nodeCache.has(nodeId)) return state.nodeCache.get(nodeId);
        if (state.detailCache.has(nodeId)) {
            const node = state.detailCache.get(nodeId).node;
            state.nodeCache.set(nodeId, node);
            return node;
        }
        const detail = await request(repoPath('/graph/nodes/' + nodeId));
        state.detailCache.set(nodeId, detail);
        state.nodeCache.set(nodeId, detail.node);
        return detail.node;
    }

    async function renderTraversal(mode) {
        const nodeId = state.selectedNodeId;
        if (!nodeId) {
            renderEmptyGraph('Select a class or method node first (search on the left or click the architecture graph).');
            showBanner('<strong>' + (mode === 'CALLS' ? 'Call graph' : 'Impact') +
                '</strong> · waiting for a selected node');
            return;
        }
        const depth = Number($('depth-select').value);
        const base = '/graph/nodes/' + nodeId + '/';
        try {
            const root = await nodeSummary(nodeId);
            if (mode === 'CALLS') {
                const result = await request(repoPath(base + 'callers?depth=' + depth));
                buildTraversalGraph(root, result, 'Callers of <strong>' + esc(root.name) + '</strong> · ' +
                    Math.max(0, depth) + ' hops · ' + result.nodes.length + ' callers · ' + result.edges.length + ' CALLS edges');
            } else {
                const [result, tests] = await Promise.all([
                    request(repoPath(base + 'impact?depth=' + depth)),
                    request(repoPath(base + 'affected-tests?depth=' + depth))
                ]);
                state.affected = { nodeId, tests: tests.tests || [], count: tests.count || 0 };
                buildTraversalGraph(root, result, 'Impact of <strong>' + esc(root.name) + '</strong> · ' +
                    result.nodes.length + ' impacted nodes · ' + tests.count + ' affected test methods');
                const detail = state.detailCache.get(nodeId);
                if (detail && state.tab === 'inspector') showInspectorHtml(renderNodeHtml(detail));
            }
        } catch (error) {
            renderEmptyGraph(error.message);
        }
    }

    function buildTraversalGraph(root, result, banner) {
        const nodes = [];
        const seen = new Set();
        const push = (summary, extra) => {
            if (!summary || seen.has(summary.id)) return;
            seen.add(summary.id);
            nodes.push(Object.assign({
                id: summary.id,
                nodeId: summary.id,
                kind: summary.kind,
                name: summary.name,
                qualifiedName: summary.qualifiedName,
                filePath: summary.filePath,
                summary
            }, extra || {}));
        };
        push(root, { focal: true });
        (result.nodes || []).forEach((entry) => push(entry.node, { depth: entry.depth }));
        nodes.forEach((node) => { node.r = radiusFor(node); });
        const links = (result.edges || []).map((edge) => ({
            id: edge.id,
            source: edge.sourceNodeId,
            target: edge.targetNodeId,
            kind: edge.kind,
            resolution: edge.resolution,
            filePath: edge.filePath,
            lineNumber: edge.lineNumber,
            evidence: edge.evidence
        }));
        setGraph(nodes, links, { fit: true, banner });
    }

    async function renderFlowPicker() {
        try {
            const page = await request(repoPath('/graph/nodes?kind=API_ENDPOINT&size=200'));
            const items = page.content || [];
            state.flowPicker = true;
            state.flowRoot = null;
            state.view = 'FLOW';
            syncViewChrome();
            if (!items.length) {
                renderEmptyGraph('No API_ENDPOINT nodes were found. Spring @RequestMapping handlers are required.');
                showBanner('<strong>Request flow</strong> · no endpoints detected');
                return;
            }
            const nodes = items.map((item) => ({
                id: item.id,
                nodeId: item.id,
                kind: 'API_ENDPOINT',
                name: (item.httpMethod || '') + ' ' + (item.route || item.name),
                qualifiedName: item.qualifiedName,
                signature: item.signature,
                filePath: item.filePath,
                startLine: item.startLine,
                summary: item
            }));
            layoutPickerCards(nodes);
            setCardGraph(nodes, [], {
                fit: true,
                banner: '<strong>Request flow</strong> · select an endpoint to trace Controller → Service → Repository → Entity'
            });
        } catch (error) {
            renderEmptyGraph(error.message);
        }
    }

    async function renderFlow(root) {
        state.flowRoot = root;
        state.flowPicker = false;
        state.view = 'FLOW';
        syncViewChrome();
        const depth = Number($('depth-select').value);
        try {
            const result = await request(repoPath('/graph/api-flows/' + root.id + '?depth=' + depth));
            state.flowResult = result;
            const nodes = [];
            const seen = new Set();
            const push = (summary, extra) => {
                if (!summary || seen.has(summary.id)) return;
                seen.add(summary.id);
                nodes.push(Object.assign({
                    id: summary.id,
                    nodeId: summary.id,
                    kind: summary.kind,
                    name: summary.name,
                    qualifiedName: summary.qualifiedName,
                    signature: summary.signature,
                    filePath: summary.filePath,
                    startLine: summary.startLine,
                    summary
                }, extra || {}));
            };
            push(root, { focal: true, depth: 0 });
            (result.nodes || []).forEach((entry) => push(entry.node, { depth: entry.depth }));
            const links = (result.edges || []).map((edge) => ({
                id: edge.id,
                source: edge.sourceNodeId,
                target: edge.targetNodeId,
                kind: edge.kind,
                resolution: edge.resolution,
                filePath: edge.filePath,
                lineNumber: edge.lineNumber,
                evidence: edge.evidence
            }));
            const lanes = layoutFlowCards(nodes, links);
            const resolutions = new Map();
            links.forEach((link) => {
                const key = link.resolution || 'UNSPECIFIED';
                resolutions.set(key, (resolutions.get(key) || 0) + 1);
            });
            const breakdown = Array.from(resolutions.entries())
                .map(([key, count]) => esc(key) + ' ' + count).join(' · ');
            setCardGraph(nodes, links, {
                fit: true,
                lanes,
                banner: '<strong>' + esc(root.name) + '</strong> · ' + result.nodes.length +
                    ' downstream nodes · ' + result.edges.length + ' evidence edges · ' + breakdown
            });
            renderFlowPanel(root, result);
        } catch (error) {
            renderEmptyGraph(error.message);
        }
    }

    async function showCycles() {
        try {
            const cycles = await request(repoPath('/graph/cycles'));
            state.cycles = cycles;
            updateStats(state.summary, cycles);
            if (!cycles.count) {
                toast('No circular dependencies across type edges.', true);
                renderCyclesPanel(cycles);
                setTab('inspector');
                return;
            }
            const nodes = [];
            const seen = new Set();
            cycles.cycles.forEach((cycle) => {
                cycle.nodes.forEach((summary) => {
                    if (seen.has(summary.id)) return;
                    seen.add(summary.id);
                    nodes.push({
                        id: summary.id,
                        nodeId: summary.id,
                        kind: summary.kind,
                        name: summary.name,
                        qualifiedName: summary.qualifiedName,
                        filePath: summary.filePath,
                        summary,
                        r: radiusFor({ kind: summary.kind }) + 1
                    });
                });
            });
            renderCyclesPanel(cycles);
            setTab('inspector');
            setGraph(nodes, [], {
                fit: true,
                banner: '<strong>' + cycles.count + ' circular components</strong> · ' + nodes.length +
                    ' types · edges omitted from the canvas; the component topology is listed in the inspector'
            });
        } catch (error) {
            toast(error.message);
        }
    }

    async function tracePaths() {
        const from = state.selectedNodeId;
        const to = state.pathTarget;
        if (!from || !to || from === to) {
            toast('Select a node and a different path target first.');
            return;
        }
        try {
            const result = await request(repoPath('/graph/nodes/' + from +
                '/paths?targetNodeId=' + to + '&maxLength=6'));
            state.pathsResult = result;
            if (!result.pathCount) {
                toast('No path found within 6 edges in either direction.');
                setTab('inspector');
                showInspectorHtml(renderNodeHtml(state.detailCache.get(from),
                    '<div class="edge-item">No dependency path found between the selected nodes.</div>'));
                return;
            }
            const nodes = [];
            const seen = new Set();
            const links = [];
            const linkSeen = new Set();
            result.paths.forEach((path) => {
                path.nodes.forEach((summary) => {
                    if (seen.has(summary.id)) return;
                    seen.add(summary.id);
                    nodes.push({
                        id: summary.id, nodeId: summary.id, kind: summary.kind, name: summary.name,
                        qualifiedName: summary.qualifiedName, filePath: summary.filePath,
                        summary, r: radiusFor({ kind: summary.kind }) + 0.5
                    });
                });
                path.edges.forEach((edge) => {
                    if (linkSeen.has(edge.id)) return;
                    linkSeen.add(edge.id);
                    links.push({
                        id: edge.id,
                        source: edge.sourceNodeId,
                        target: edge.targetNodeId,
                        kind: edge.kind,
                        resolution: edge.resolution,
                        filePath: edge.filePath,
                        lineNumber: edge.lineNumber,
                        evidence: edge.evidence
                    });
                });
            });
            setGraph(nodes, links, {
                fit: true,
                banner: '<strong>' + result.pathCount + ' shortest paths</strong> · ' +
                    esc(result.direction.toLowerCase()) + ' direction · max 6 edges'
            });
            setTab('inspector');
            const pathsHtml = result.paths.map((path, index) => {
                const hops = path.nodes.map((node) =>
                    '<span class="hop" data-node="' + esc(node.id) + '">' + esc(node.name) + '</span>'
                ).join('<span class="arrow">→</span>');
                const evidence = path.edges.map((edge) =>
                    '<div class="mono">' + esc(edge.kind) + ' · ' + esc(edge.filePath) + ':' +
                    edge.lineNumber + '</div>'
                ).join('');
                return '<div class="path-result"><div>#' + (index + 1) + ' ' + hops + '</div>' + evidence + '</div>';
            }).join('');
            showInspectorHtml('<div class="panel-head">' + kindBadge('PATH') +
                '<h2>Dependency paths</h2><div class="qname">' + esc(result.direction) +
                ' direction</div></div><section class="section">' + pathsHtml + '</section>');
        } catch (error) {
            toast(error.message);
        }
    }

    function renderFlowPanel(root, result) {
        const byDepth = new Map();
        (result.nodes || []).forEach((entry) => {
            const list = byDepth.get(entry.depth) || [];
            list.push(entry.node);
            byDepth.set(entry.depth, list);
        });
        const resolutionCounts = new Map();
        (result.edges || []).forEach((edge) => {
            const key = edge.resolution || 'UNSPECIFIED';
            resolutionCounts.set(key, (resolutionCounts.get(key) || 0) + 1);
        });
        const chips = Array.from(resolutionCounts.entries())
            .map(([key, count]) => '<span class="chip ' +
                (key === 'RESOLVED' || key === 'ANNOTATION' ? 'good' : key === 'UNRESOLVED' ? 'bad' : 'warn') +
                '">' + esc(key) + ': ' + count + '</span>').join('');
        const depthBlocks = Array.from(byDepth.keys()).sort((a, b) => a - b).map((depth) => {
            const items = byDepth.get(depth).map((node) =>
                '<div class="traversal-item" data-node="' + esc(node.id) + '"><span class="name">' +
                kindBadge(node.kind) + ' ' + esc(node.name) + '</span><span class="depth">d' + depth + '</span></div>'
            ).join('');
            return '<div class="section"><div class="section-title">Depth ' + depth + '</div>' + items + '</div>';
        }).join('');
        const edgeBlocks = (result.edges || []).slice(0, 60).map((edge) =>
            '<div class="edge-item" data-node="' + esc(edge.targetNodeId) + '" style="--ec:' +
            (EDGE_COLORS[edge.kind] || '#4b5563') + '"><div class="row">' + kindBadge(edge.kind) +
            '<span class="target">' + esc(edge.targetNodeName || edge.targetLabel) + '</span>' +
            (edge.resolution ? '<span class="chip">' + esc(edge.resolution) + '</span>' : '') +
            '</div><div class="meta">' + esc(edge.filePath) + ':' + edge.lineNumber + '</div>' +
            (edge.evidence ? '<div class="evidence">' + esc(edge.evidence) + '</div>' : '') + '</div>'
        ).join('');
        const allEdges = (result.edges || []).length;
        showInspectorHtml(
            '<div class="panel-head">' + kindBadge('API_ENDPOINT') + '<h2>' + esc(root.name) + '</h2>' +
            '<div class="fileline">' + esc(root.filePath || '') + (root.startLine ? ':' + root.startLine : '') + '</div></div>' +
            '<div class="action-row"><button data-act="flow-picker">Choose another endpoint</button></div>' +
            '<section class="section"><div class="section-title">Resolution</div><div class="chip-list">' +
            (chips || '<span class="muted">No edges</span>') + '</div>' +
            '<p class="muted" style="font-size:10.5px;margin:6px 0 0">ANNOTATION/CONVENTION edges come from Spring annotations or naming conventions; UNRESOLVED endpoints are omitted, never guessed.</p></section>' +
            depthBlocks +
            '<section class="section"><div class="section-title">Edges (' + allEdges + ')</div>' +
            (allEdges > 60 ? '<p class="muted" style="font-size:10px">Showing first 60 of ' + allEdges + '</p>' : '') +
            edgeBlocks + '</section>'
        );
    }

    /* ----------------------------------------------------------- inspector */

    function showInspectorHtml(html) {
        state.inspectorHtml = html;
        if (state.tab === 'inspector') $('inspector-body').innerHTML = html;
    }

    function setTab(tab) {
        state.tab = tab;
        $('tab-inspector').classList.toggle('active', tab === 'inspector');
        $('tab-scenario').classList.toggle('active', tab === 'scenario');
        $('tab-report').classList.toggle('active', tab === 'report');
        $('tab-execution').classList.toggle('active', tab === 'execution');
        const body = $('inspector-body');
        if (tab === 'inspector') {
            body.innerHTML = state.inspectorHtml || '<div class="empty-panel"><h3>No node selected</h3></div>';
        } else if (tab === 'scenario') {
            renderScenarioPanel();
        } else if (tab === 'report') {
            renderReportPanel();
        } else if (tab === 'execution') {
            renderExecutionPanel();
        }
    }

    async function selectNode(nodeId, summary) {
        state.selectedNodeId = nodeId;
        state.selectedGroupId = null;
        if (summary) state.nodeCache.set(nodeId, summary);
        updateSelectionClass();
        try {
            let detail = state.detailCache.get(nodeId);
            if (!detail) {
                detail = await request(repoPath('/graph/nodes/' + nodeId));
                state.detailCache.set(nodeId, detail);
            }
            state.nodeCache.set(nodeId, detail.node);
            setTab('inspector');
            showInspectorHtml(renderNodeHtml(detail));
        } catch (error) {
            toast(error.message);
        }
    }

    function selectGroup(archNode) {
        state.selectedGroupId = archNode.id;
        state.selectedNodeId = archNode.id;
        updateSelectionClass();
        setTab('inspector');
        showInspectorHtml(renderGroupHtml(archNode));
    }

    function renderGroupHtml(group) {
        const arch = state.arch;
        const nameOf = new Map((arch ? arch.nodes : []).map((node) => [node.id, node]));
        const edges = (arch ? arch.edges : []).filter((edge) =>
            edge.sourceId === group.id || edge.targetId === group.id);
        const rows = edges.slice(0, 80).map((edge) => {
            const outgoing = edge.sourceId === group.id;
            const other = nameOf.get(outgoing ? edge.targetId : edge.sourceId);
            const otherName = other ? other.name : (outgoing ? edge.targetId : edge.sourceId);
            return '<div class="edge-item" data-node="' + (other && other.nodeId ? esc(other.nodeId) : '') +
                '" style="--ec:' + (EDGE_COLORS[edge.kind] || '#4b5563') + '"><div class="row">' +
                kindBadge(edge.kind) + '<span class="target">' + (outgoing ? '→ ' : '← ') +
                esc(otherName) + '</span><span class="chip">×' + edge.weight + '</span></div>' +
                '<div class="meta">' + esc(edge.filePath || '') + (edge.lineNumber ? ':' + edge.lineNumber : '') +
                '</div>' + (edge.evidence ? '<div class="evidence">' + esc(edge.evidence) + '</div>' : '') + '</div>';
        }).join('');
        return '<div class="panel-head">' + kindBadge(group.kind) + '<h2>' + esc(group.name) + '</h2>' +
            '<div class="qname">' + esc(group.qualifiedName || '') + '</div>' +
            '<div class="fileline">' + esc(group.filePath || '') + '</div></div>' +
            '<div class="chip-list"><span class="chip">' + group.typeCount + ' types</span>' +
            '<span class="chip">' + group.methodCount + ' methods</span>' +
            '<span class="chip">' + group.testCount + ' test methods</span></div>' +
            '<section class="section"><div class="section-title">Cross-group edges (' + edges.length + ')</div>' +
            (rows || '<div class="result-empty">No cross-group dependencies stored for this node.</div>') +
            (edges.length > 80 ? '<p class="muted" style="font-size:10px">Showing first 80.</p>' : '') +
            '</section>';
    }

    function renderNodeHtml(detail, extraSection = '') {
        if (!detail) {
            return '<div class="empty-panel"><h3>Node unavailable</h3><p>The node could not be loaded.</p></div>';
        }
        const node = detail.node;
        const isApi = node.kind === 'API_ENDPOINT';
        const annotations = node.annotations
            ? node.annotations.split(',').map((name) => name.trim()).filter(Boolean)
            : [];
        const outgoing = detail.outgoing || [];
        const incoming = detail.incoming || [];
        const canPath = state.pathTarget && state.pathTarget !== node.id;
        const isTest = node.test ? '<span class="chip good">test method</span>' : '';
        const actions =
            '<div class="action-row">' +
            '<button data-act="callers">Trace callers</button>' +
            '<button data-act="impact">Impact</button>' +
            '<button data-act="flow"' + (isApi ? '' : ' disabled title="Select an API_ENDPOINT node"') + '>Request flow</button>' +
            '<button data-act="tests"' + (node.kind === 'METHOD' ? '' : ' disabled') + '>Affected tests</button>' +
            '<button data-act="target">Set path target</button>' +
            (canPath ? '<button data-act="paths">Trace paths →</button>' : '') +
            '<button data-act="link" data-node-id="' + esc(node.id) + '">Link to scenario</button>' +
            '</div>';
        const source = detail.sourceExcerpt
            ? '<section class="section"><div class="section-title">Source · lines ' + node.startLine + '–' +
              node.endLine + (detail.sourceTruncated ? ' (truncated)' : '') + '</div>' +
              '<pre class="source">' + esc(detail.sourceExcerpt) + '</pre></section>'
            : '<section class="section"><div class="result-empty">No source excerpt stored for this node.</div></section>';

        const edgeSection = (title, edges, dir) => {
            const rows = edges.slice(0, 60).map((edge) => edgeHtml(edge, dir)).join('');
            return '<div class="section"><div class="section-title">' + title + ' (' + edges.length + ')</div>' +
                (rows || '<div class="result-empty">None stored.</div>') +
                (edges.length > 60 ? '<p class="muted" style="font-size:10px">Showing first 60.</p>' : '') +
                '</div>';
        };

        let affected = '';
        if (state.affected && state.affected.nodeId === node.id) {
            const rows = state.affected.tests.slice(0, 40).map((test) =>
                '<div class="traversal-item" data-node="' + esc(test.test.id) + '"><span class="name">' +
                esc(test.test.name) + '</span><span class="depth">d' + test.depth + '</span></div>').join('');
            affected = '<section class="section"><div class="section-title">Affected test methods (' +
                state.affected.count + ')</div>' +
                (rows || '<div class="result-empty">No test methods reach this node.</div>') + '</section>';
        }

        return '<div class="panel-head">' + kindBadge(node.kind) + isTest +
            '<h2>' + esc(node.name) + '</h2>' +
            '<div class="qname">' + esc(node.qualifiedName || '') + '</div>' +
            '<div class="fileline">' + esc(node.filePath || '') + ':' + node.startLine + '–' + node.endLine + '</div>' +
            '</div>' +
            (annotations.length ? '<div class="annotation-row">' +
                annotations.map((name) => '<span class="annotation">@' + esc(name) + '</span>').join('') +
                '</div>' : '') +
            (node.signature ? '<div class="mono" style="font-size:10px;color:#8b97a8;margin-bottom:6px;word-break:break-all">' +
                esc(node.signature) + '</div>' : '') +
            (node.httpMethod || node.route ? '<div class="chip-list"><span class="chip warn">' +
                esc(node.httpMethod || '') + ' ' + esc(node.route || '') + '</span></div>' : '') +
            (node.tableName ? '<div class="chip-list"><span class="chip">table ' + esc(node.tableName) + '</span></div>' : '') +
            actions +
            extraSection +
            source +
            edgeSection('Outgoing dependencies', outgoing, 'out') +
            edgeSection('Incoming dependencies', incoming, 'in') +
            affected;
    }

    function edgeHtml(edge, dir) {
        const outgoing = dir === 'out';
        const targetId = outgoing ? edge.targetNodeId : edge.sourceNodeId;
        const label = outgoing ? (edge.targetNodeName || edge.targetLabel || 'unresolved') : edge.sourceNodeName;
        const color = EDGE_COLORS[edge.kind] || '#4b5563';
        const resolution = edge.resolution
            ? '<span class="chip ' + (edge.resolution === 'RESOLVED' ? 'good' :
                edge.resolution === 'UNRESOLVED' ? 'bad' : 'warn') + '">' + esc(edge.resolution) + '</span>'
            : '';
        return '<div class="edge-item" data-node="' + (targetId ? esc(targetId) : '') + '" style="--ec:' + color + '">' +
            '<div class="row">' + kindBadge(edge.kind) + '<span class="target">' +
            (outgoing ? '→ ' : '← ') + esc(label) + '</span>' + resolution + '</div>' +
            '<div class="meta">' + esc(edge.filePath || '') + ':' + edge.lineNumber + '</div>' +
            (edge.evidence ? '<div class="evidence">' + esc(edge.evidence) + '</div>' : '') + '</div>';
    }

    function renderCyclesPanel(cycles) {
        if (!cycles || !cycles.cycles.length) {
            showInspectorHtml('<div class="empty-panel"><h3>No circular dependencies</h3>' +
                '<p>No strongly connected component was found across stored DEPENDS_ON, EXTENDS and IMPLEMENTS type edges.</p></div>');
            return;
        }
        const blocks = cycles.cycles.map((cycle, index) => {
            const nodes = cycle.nodes.map((node) =>
                '<div class="traversal-item" data-node="' + esc(node.id) + '"><span class="name">' +
                kindBadge(node.kind) + ' ' + esc(node.name) + '</span><span class="depth">' +
                esc(node.filePath ? node.filePath.split('/').pop() : '') + ':' + node.startLine + '</span></div>'
            ).join('');
            const kinds = cycle.edgeKinds.map((kind) => '<span class="chip">' + esc(kind) + '</span>').join('');
            return '<div class="section"><div class="section-title">Component ' + (index + 1) + ' · ' +
                cycle.nodeCount + ' types · ' + cycle.edgeCount + ' edges</div>' +
                '<div class="chip-list">' + kinds + '</div>' + nodes + '</div>';
        }).join('');
        showInspectorHtml('<div class="panel-head">' + kindBadge('CYCLE') + '<h2>' + cycles.count +
            ' circular components</h2><div class="fileline">Computed with Tarjan SCC over stored type edges</div></div>' +
            blocks);
    }

    function renderScenarioPanel() {
        const body = $('inspector-body');
        if (!state.repo || state.repo.status !== 'READY') {
            body.innerHTML = '<div class="empty-panel"><h3>Scenarios unavailable</h3>' +
                '<p>A READY repository is required before behaviour scenarios can be captured.</p></div>';
            return;
        }
        if (!state.scenario) {
            const items = state.scenarios.map((scenario) =>
                '<div class="result-item" data-scenario="' + esc(scenario.id) + '"><div class="row">' +
                '<span class="name">' + esc(scenario.name) + '</span>' + kindBadge(scenario.type) + '</div>' +
                '<div class="meta">' + esc(scenario.status) + ' · ' + scenario.captureCount + ' captures · ' +
                scenario.linkedNodeCount + ' links · ' + scenario.testEvidenceCount + ' tests</div></div>'
            ).join('');
            body.innerHTML = '<div class="empty-panel"><h3>Behaviour capture</h3>' +
                '<p>Create a scenario in the left panel, then record its API exchanges, tests and invariants and link it to graph nodes.</p></div>' +
                (items ? '<div class="section"><div class="section-title">Scenarios</div>' + items + '</div>' : '');
            bindScenarioCards();
            return;
        }
        const detail = state.scenario;
        const s = detail.scenario;
        const linkTarget = state.selectedNodeId && !state.selectedGroupId
            ? state.nodeCache.get(state.selectedNodeId) : null;
        const linkEvidence = linkTarget
            ? linkTarget.filePath + (linkTarget.startLine ? ':' + linkTarget.startLine + '-' + linkTarget.endLine : '')
            : '';
        const captures = detail.captures.map((capture) => {
            const status = capture.responseStatus ? ' · ' + capture.responseStatus : '';
            return '<div class="capture-item"><div class="row">' + kindBadge(capture.kind) +
                '<span class="chip ' + (OUTCOME_CLASS[capture.outcome] || '') + '">' + esc(capture.outcome) + '</span>' +
                '<span class="meta">' + esc(capture.source) + status + (capture.durationMs != null ? ' · ' + capture.durationMs + 'ms' : '') + '</span></div>' +
                '<div class="meta">' + esc((capture.httpMethod || '') + ' ' + (capture.path || '')) + '</div>' +
                (capture.notes ? '<div class="meta">' + esc(capture.notes) + '</div>' : '') +
                (capture.responseBody ? '<pre class="source">' + esc(truncate(capture.responseBody, 400)) + '</pre>' : '') +
                '<div class="meta">' + esc(fmtDate(capture.observedAt)) + '</div></div>';
        }).join('');
        const tests = detail.testEvidence.map((test) =>
            '<div class="capture-item"><div class="row"><span class="name">' + esc(test.testName) + '</span>' +
            '<span class="chip ' + (OUTCOME_CLASS[test.status] || '') + '">' + esc(test.status) + '</span></div>' +
            '<div class="meta">' + esc(test.source) + (test.suite ? ' · ' + esc(test.suite) : '') +
            (test.durationMs != null ? ' · ' + test.durationMs + 'ms' : '') +
            (test.testNodeName ? ' · ' + esc(test.testNodeName) : '') + '</div>' +
            (test.evidenceUrl ? '<div class="meta">' + esc(test.evidenceUrl) + '</div>' : '') + '</div>'
        ).join('');
        const invariants = detail.invariants.map((invariant) =>
            '<div class="capture-item"><div class="row"><span class="name">' + esc(invariant.name) + '</span>' +
            '<span class="chip ' + (invariant.severity === 'CRITICAL' || invariant.severity === 'HIGH' ? 'bad' : 'warn') + '">' +
            esc(invariant.severity) + '</span></div><div class="meta">' + esc(invariant.statement) + '</div>' +
            '<div class="meta">' + esc(invariant.verificationStatus) + '</div></div>'
        ).join('');
        const links = detail.links.map((link) =>
            '<div class="capture-item"><div class="row"><span class="name hop" data-node="' + esc(link.nodeId) + '">' +
            esc(link.nodeName) + '</span><span class="chip">' + esc(link.relation) + '</span></div>' +
            '<div class="meta">' + esc(link.filePath || '') + (link.startLine ? ':' + link.startLine : '') + '</div>' +
            (link.evidence ? '<div class="meta">' + esc(link.evidence) + '</div>' : '') + '</div>'
        ).join('');

        body.innerHTML =
            '<div class="panel-head">' + kindBadge(s.type) +
            '<h2>' + esc(s.name) + '</h2>' +
            '<div class="qname">' + esc(s.status) + (s.entryNodeName ? ' · entry: ' + esc(s.entryNodeName) : ' · no entry node') + '</div>' +
            (s.description ? '<div class="fileline">' + esc(s.description) + '</div>' : '') + '</div>' +
            '<div class="action-row"><button data-act="refresh-scenario">Refresh</button>' +
            '<button data-act="delete-scenario">Delete scenario</button>' +
            '<button data-act="back-scenarios">All scenarios</button></div>' +

            '<section class="section"><div class="section-title">Link graph node</div>' +
            '<div class="form-grid">' +
            '<label>Relation<select id="link-relation" class="control">' +
            '<option value="ENTRY_POINT">Entry point</option><option value="EXERCISES">Exercises</option>' +
            '<option value="VERIFIES">Verifies</option><option value="IMPACTS">Impacts</option></select></label>' +
            '<label>Selected node<input id="link-node" class="control" readonly value="' +
            esc(linkTarget ? linkTarget.name : 'none selected') + '"></label>' +
            '<label class="wide">Evidence<input id="link-evidence" class="control" maxlength="1000" value="' +
            esc(linkEvidence) + '"></label></div>' +
            '<div class="form-actions"><button class="primary small" id="link-submit"' +
            (linkTarget ? '' : ' disabled') + '>Link selected node</button></div>' +
            (links || '<div class="result-empty">No graph links yet.</div>') + '</section>' +

            '<section class="section"><div class="section-title">Captures (' + detail.captures.length + ')</div>' +
            '<div class="form-grid">' +
            '<label>Kind<select id="cap-kind" class="control"><option>API_EXCHANGE</option><option>EVENT</option><option>TEST_OBSERVATION</option></select></label>' +
            '<label>Source<select id="cap-source" class="control"><option>MANUAL_RECORDING</option><option>IMPORTED</option><option>AUTOMATED_TEST</option></select></label>' +
            '<label>HTTP method<input id="cap-method" class="control" value="GET" maxlength="16"></label>' +
            '<label>Path<input id="cap-path" class="control" value="/api/v1/" maxlength="512"></label>' +
            '<label>Status<input id="cap-status" class="control" type="number" min="100" max="599" value="200"></label>' +
            '<label>Duration ms<input id="cap-duration" class="control" type="number" min="0" value="42"></label>' +
            '<label>Outcome<select id="cap-outcome" class="control"><option>PASSED</option><option>FAILED</option>' +
            '<option>ERROR</option><option>SKIPPED</option><option>UNKNOWN</option></select></label>' +
            '<label class="wide">Notes<textarea id="cap-notes" class="control" maxlength="2000"></textarea></label></div>' +
            '<div class="form-actions"><button class="primary small" id="cap-submit">Record capture</button></div>' +
            (captures || '<div class="result-empty">No captures recorded.</div>') + '</section>' +

            '<section class="section"><div class="section-title">Business invariants (' + detail.invariants.length + ')</div>' +
            '<div class="form-grid">' +
            '<label>Name<input id="inv-name" class="control" maxlength="200"></label>' +
            '<label>Severity<select id="inv-severity" class="control"><option>MEDIUM</option><option>LOW</option>' +
            '<option>HIGH</option><option>CRITICAL</option></select></label>' +
            '<label class="wide">Statement<textarea id="inv-statement" class="control" maxlength="2000"></textarea></label></div>' +
            '<div class="form-actions"><button class="primary small" id="inv-submit">Add invariant</button></div>' +
            (invariants || '<div class="result-empty">No invariants recorded.</div>') + '</section>' +

            '<section class="section"><div class="section-title">Test evidence (' + detail.testEvidence.length + ')</div>' +
            '<div class="form-grid">' +
            '<label>Test name<input id="test-name" class="control" maxlength="512"></label>' +
            '<label>Status<select id="test-status" class="control"><option>PASSED</option><option>FAILED</option>' +
            '<option>ERROR</option><option>SKIPPED</option></select></label>' +
            '<label>Duration ms<input id="test-duration" class="control" type="number" min="0"></label>' +
            '<label>Source<select id="test-source" class="control"><option>AUTOMATED_TEST</option>' +
            '<option>MANUAL_RECORDING</option><option>IMPORTED</option></select></label>' +
            '<label class="wide">Evidence URL<input id="test-url" class="control" maxlength="1000"></label></div>' +
            '<div class="form-actions"><button class="primary small" id="test-submit">Record test result</button></div>' +
            (tests || '<div class="result-empty">No test evidence recorded.</div>') + '</section>';

        bindScenarioPanel();
    }

    function bindScenarioCards() {
        $('inspector-body').querySelectorAll('[data-scenario]').forEach((item) => {
            item.addEventListener('click', () => safe(openScenario(item.dataset.scenario)));
        });
    }

    function bindScenarioPanel() {
        const body = $('inspector-body');
        const sid = state.scenario.scenario.id;
        const on = (id, event, handler) => {
            const el = document.getElementById(id);
            if (el) el.addEventListener(event, handler);
        };
        on('link-submit', 'click', () => {
            const nodeId = state.selectedNodeId;
            if (!nodeId || state.selectedGroupId) {
                toast('Select a class, method or endpoint node first.');
                return;
            }
            safe(request(repoPath('/scenarios/' + sid + '/links'), {
                method: 'POST',
                json: {
                    nodeId,
                    relation: $('link-relation').value,
                    evidence: $('link-evidence').value.trim() || null
                }
            }).then((detail) => {
                state.scenario = detail;
                refreshScenarioSummary(detail.scenario);
                renderScenarioPanel();
                toast('Node linked to scenario.', true);
            }));
        });
        on('cap-submit', 'click', () => {
            const kind = $('cap-kind').value;
            const method = $('cap-method').value.trim();
            const path = $('cap-path').value.trim();
            const statusRaw = $('cap-status').value.trim();
            const durationRaw = $('cap-duration').value.trim();
            const bodyOut = {
                kind,
                source: $('cap-source').value,
                outcome: $('cap-outcome').value,
                httpMethod: kind === 'API_EXCHANGE' ? method || null : null,
                path: path || null,
                responseStatus: statusRaw ? Number(statusRaw) : null,
                durationMs: durationRaw ? Number(durationRaw) : null,
                notes: $('cap-notes').value.trim() || null
            };
            if (kind === 'API_EXCHANGE' && !path.startsWith('/')) {
                toast('API exchange captures require a path starting with /.');
                return;
            }
            safe(request(repoPath('/scenarios/' + sid + '/captures'), { method: 'POST', json: bodyOut })
                .then((detail) => {
                    state.scenario = detail;
                    refreshScenarioSummary(detail.scenario);
                    renderScenarioPanel();
                    toast('Capture recorded.', true);
                }));
        });
        on('inv-submit', 'click', () => {
            const name = $('inv-name').value.trim();
            const statement = $('inv-statement').value.trim();
            if (!name || !statement) {
                toast('Invariant name and statement are required.');
                return;
            }
            safe(request(repoPath('/scenarios/' + sid + '/invariants'), {
                method: 'POST',
                json: { name, statement, severity: $('inv-severity').value }
            }).then((detail) => {
                state.scenario = detail;
                refreshScenarioSummary(detail.scenario);
                renderScenarioPanel();
                toast('Invariant added.', true);
            }));
        });
        on('test-submit', 'click', () => {
            const testName = $('test-name').value.trim();
            if (!testName) {
                toast('Test name is required.');
                return;
            }
            const durationRaw = $('test-duration').value.trim();
            safe(request(repoPath('/scenarios/' + sid + '/tests'), {
                method: 'POST',
                json: {
                    testName,
                    status: $('test-status').value,
                    source: $('test-source').value,
                    durationMs: durationRaw ? Number(durationRaw) : null,
                    evidenceUrl: $('test-url').value.trim() || null
                }
            }).then((detail) => {
                state.scenario = detail;
                refreshScenarioSummary(detail.scenario);
                renderScenarioPanel();
                toast('Test evidence recorded.', true);
            }));
        });
        body.querySelectorAll('[data-act]').forEach((button) => {
            button.addEventListener('click', () => {
                const act = button.dataset.act;
                if (act === 'refresh-scenario') {
                    safe(openScenario(sid, true));
                } else if (act === 'delete-scenario') {
                    if (!window.confirm('Delete scenario "' + state.scenario.scenario.name + '" and its evidence?')) return;
                    safe(request(repoPath('/scenarios/' + sid), { method: 'DELETE' }).then(() => {
                        state.scenarios = state.scenarios.filter((item) => item.id !== sid);
                        state.scenario = null;
                        $('tab-scenario').disabled = true;
                        renderScenarios();
                        setTab('inspector');
                        toast('Scenario deleted.', true);
                    }));
                } else if (act === 'back-scenarios') {
                    state.scenario = null;
                    $('tab-scenario').disabled = true;
                    setTab('inspector');
                }
            });
        });
    }

    /* ------------------------------------------------------------ scenario */

    function refreshScenarioSummary(summary) {
        const index = state.scenarios.findIndex((item) => item.id === summary.id);
        if (index >= 0) state.scenarios[index] = summary;
        else state.scenarios.unshift(summary);
        renderScenarios();
    }

    function renderScenarios() {
        const list = $('scenario-list');
        if (!state.repo || state.repo.status !== 'READY') {
            list.innerHTML = '<div class="result-empty">Upload and parse a repository first.</div>';
            return;
        }
        if (!state.scenarios.length) {
            list.innerHTML = '<div class="result-empty">No scenarios yet.</div>';
            return;
        }
        list.innerHTML = '';
        state.scenarios.forEach((scenario) => {
            const item = document.createElement('div');
            item.className = 'result-item';
            item.innerHTML = '<div class="row"><span class="name">' + esc(scenario.name) + '</span>' +
                '<span class="chip">' + esc(scenario.status) + '</span></div>' +
                '<div class="meta">' + esc(scenario.type) + ' · ' + scenario.captureCount + ' captures · ' +
                scenario.linkedNodeCount + ' links</div>';
            item.addEventListener('click', () => safe(openScenario(scenario.id)));
            list.appendChild(item);
        });
    }

    async function openScenario(id, force) {
        if (state.scenario && state.scenario.scenario.id === id && !force) {
            setTab('scenario');
            return;
        }
        const detail = await request(repoPath('/scenarios/' + id));
        state.scenario = detail;
        $('tab-scenario').disabled = false;
        setTab('scenario');
    }

    /* -------------------------------------------------------------- replay */

    function renderVersions() {
        const list = $('version-list');
        if (!state.repo || state.repo.status !== 'READY') {
            list.innerHTML = '<span class="muted" style="font-size:10px">Requires a READY repository.</span>';
            return;
        }
        list.innerHTML = state.versions.length
            ? state.versions.map((version) => '<span class="chip ' +
                (version.role === 'BASELINE' ? 'good' : 'warn') + '">' + esc(version.role) + ': ' +
                esc(version.name) + '</span>').join('')
            : '<span class="result-empty">No versions defined.</span>';
        fillPlanSelects();
    }

    function fillPlanSelects() {
        const baseline = $('plan-baseline');
        const candidate = $('plan-candidate');
        const build = (select, role, placeholder) => {
            select.innerHTML = '';
            const versions = state.versions.filter((version) => version.role === role);
            if (!versions.length) {
                select.innerHTML = '<option value="">' + placeholder + '</option>';
                return;
            }
            versions.forEach((version) => {
                const option = document.createElement('option');
                option.value = version.id;
                option.textContent = version.name;
                select.appendChild(option);
            });
        };
        build(baseline, 'BASELINE', 'No baseline version');
        build(candidate, 'CANDIDATE', 'No candidate version');
    }

    function renderPlans() {
        const list = $('plan-list');
        if (!state.repo || state.repo.status !== 'READY') {
            list.innerHTML = '';
            return;
        }
        if (!state.plans.length) {
            list.innerHTML = '<div class="result-empty">No replay plans.</div>';
            return;
        }
        list.innerHTML = '';
        state.plans.forEach((plan) => {
            const item = document.createElement('div');
            item.className = 'result-item';
            item.innerHTML = '<div class="row"><span class="name">' + esc(plan.baseline.name) + ' → ' +
                esc(plan.candidate.name) + '</span><span class="chip">' + esc(plan.status) + '</span></div>' +
                '<div class="meta">' + plan.recordedCount + '/' + plan.scenarioCount + ' behaviours recorded</div>';
            item.addEventListener('click', () => safe(loadReport(plan.id)));
            list.appendChild(item);
        });
    }

    async function loadReport(planId) {
        const report = await request(repoPath('/replay/plans/' + planId + '/report'));
        state.report = report;
        state.execPlanId = planId;
        $('tab-report').disabled = false;
        $('tab-execution').disabled = false;
        setTab('report');
    }

    async function refreshPlans() {
        state.plans = (await request(repoPath('/replay/plans'))) || [];
        renderPlans();
    }

    function renderReportPanel() {
        const body = $('inspector-body');
        const report = state.report;
        if (!report) {
            body.innerHTML = '<div class="empty-panel"><h3>No replay plan</h3>' +
                '<p>Create baseline and candidate versions, then plan a replay to compare captured evidence.</p></div>';
            return;
        }
        const summary = report.summary;
        const stat = (value, label) => '<div class="stat"><span>' + value + '</span><label>' + label + '</label></div>';
        const scenarioRows = report.scenarios.map((scenario) => {
            const comparisonClass = scenario.comparison === 'NEW_FAILURE' ? 'bad' :
                scenario.comparison === 'FIXED' ? 'good' : scenario.comparison === 'CHANGED' ? 'warn' : '';
            const options = ['PASSED', 'FAILED', 'ERROR', 'SKIPPED', 'UNKNOWN'].map((outcome) =>
                '<option' + (scenario.candidateOutcome === outcome ? ' selected' : '') + '>' + outcome + '</option>'
            ).join('');
            return '<div class="report-scenario"><div class="row"><span class="name">' +
                esc(scenario.scenarioName) + '</span><span class="chip ' + comparisonClass + '">' +
                esc(scenario.comparison) + '</span></div>' +
                '<div class="outcomes">baseline ' + esc(scenario.baselineOutcome || '—') + ' / candidate ' +
                esc(scenario.candidateOutcome || '—') + ' · ' + esc(scenario.evidenceSource) + '</div>' +
                '<div class="record"><select id="cand-' + esc(scenario.scenarioId) + '" class="control small">' +
                options + '</select><button class="ghost small" data-record="' + esc(scenario.scenarioId) +
                '">Record candidate</button></div></div>';
        }).join('');
        const findings = report.findings.map((finding) =>
            '<div class="finding" style="--fc:' + (SEVERITY_COLOR[finding.severity] || '#4b5563') + '">' +
            '<div class="title">' + esc(finding.title) + ' <span class="muted" style="font-size:9px">' +
            esc(finding.severity) + '</span></div><div class="detail">' + esc(finding.detail) + '</div></div>'
        ).join('');
        const limitations = (report.limitations || []).map((item) => '<div>· ' + esc(item) + '</div>').join('');

        body.innerHTML =
            '<div class="panel-head">' + kindBadge('REPLAY') + '<h2>' +
            esc(report.baseline.name) + ' → ' + esc(report.candidate.name) + '</h2>' +
            '<div class="qname">' + esc(report.status) + ' · execution ' + esc(report.executionStatus) +
            (report.executionAvailable ? ' (engine available)' : ' (no engine configured)') + '</div></div>' +
            '<div class="report-summary">' + stat(summary.scenarios, 'Scenarios') + stat(summary.unchanged, 'Unchanged') +
            stat(summary.changed, 'Changed') + stat(summary.newFailures, 'New failures') +
            stat(summary.fixed, 'Fixed') + stat(summary.unknown, 'Unknown') + '</div>' +
            '<div class="action-row"><button data-act="refresh-report">Refresh report</button>' +
            '<button data-act="open-execution">Open execution</button></div>' +
            '<section class="section"><div class="section-title">Findings (' + report.findings.length + ')</div>' +
            (findings || '<div class="result-empty">No findings yet.</div>') + '</section>' +
            '<section class="section"><div class="section-title">Scenarios (' + report.scenarios.length + ')</div>' +
            (scenarioRows || '<div class="result-empty">No scenarios in this plan.</div>') + '</section>' +
            '<section class="section"><div class="section-title">Limitations</div><div class="report-limits">' +
            (limitations || 'None reported.') + '</div></section>';

        body.querySelectorAll('[data-record]').forEach((button) => {
            button.addEventListener('click', () => {
                const scenarioId = button.dataset.record;
                const select = document.getElementById('cand-' + scenarioId);
                if (!select) return;
                safe(request(repoPath('/replay/plans/' + report.planId + '/scenarios/' + scenarioId + '/candidate'), {
                    method: 'POST',
                    json: { outcome: select.value, source: 'MANUAL_RECORDING' }
                }).then(() => loadReport(report.planId)).then(refreshPlans)
                    .then(() => toast('Candidate evidence recorded.', true)));
            });
        });
        body.querySelectorAll('[data-act]').forEach((button) => {
            if (button.dataset.act === 'refresh-report') {
                button.addEventListener('click', () => safe(loadReport(report.planId)));
            } else if (button.dataset.act === 'open-execution') {
                button.addEventListener('click', () => safe(openExecution(report.planId)));
            }
        });
    }

    /* ----------------------------------------------------------- execution */

    function isTerminalRun(status) {
        return status === 'COMPLETED' || status === 'FAILED' || status === 'TIMED_OUT';
    }

    function statusChip(status) {
        if (!status) return '';
        let cls = '';
        if (['PASSED', 'COMPLETED', 'EXECUTED', 'FIXED', 'AVAILABLE'].includes(status)) cls = ' good';
        else if (['FAILED', 'ERROR', 'NEW_FAILURE'].includes(status)) cls = ' bad';
        else if (['SKIPPED', 'TIMED_OUT', 'PARTIAL', 'CHANGED', 'UNKNOWN', 'NOT_EVALUATED',
            'RUNNING', 'QUEUED'].includes(status)) cls = ' warn';
        return '<span class="chip' + cls + '">' + esc(status) + '</span>';
    }

    function execStat(value, label) {
        return '<div class="stat"><span>' + esc(String(value)) + '</span><label>' + esc(label) + '</label></div>';
    }

    async function openExecution(planId) {
        if (!state.repo || state.repo.status !== 'READY') {
            toast('A READY repository is required.');
            return;
        }
        const target = planId || state.execPlanId || (state.report && state.report.planId);
        if (!target) {
            toast('Open or create a replay plan first.');
            return;
        }
        if (target !== state.execPlanId) {
            state.execPlanId = target;
            state.runs = [];
            state.runBundle = null;
            state.certificate = null;
            state.execRunId = null;
            clearTimeout(state.execTimer);
            state.execTimer = null;
        }
        $('tab-execution').disabled = false;
        setTab('execution');
        await refreshRuns();
    }

    async function refreshRuns() {
        if (!state.execPlanId) {
            renderExecutionPanel();
            return;
        }
        try {
            state.runs = (await request(repoPath('/replay/plans/' + state.execPlanId + '/runs'))) || [];
        } catch (error) {
            toast(error.message);
        }
        renderExecutionPanel();
    }

    async function startRun() {
        if (!state.execPlanId) return;
        const profile = $('exec-profile') ? $('exec-profile').value : 'FULL';
        const raw = $('exec-exclusions') ? $('exec-exclusions').value.trim() : '';
        const jsonFieldExclusions = raw
            ? raw.split(',').map((field) => field.trim()).filter(Boolean) : [];
        try {
            const run = await request(repoPath('/replay/plans/' + state.execPlanId + '/runs'), {
                method: 'POST',
                json: { profile, jsonFieldExclusions }
            });
            state.certificate = null;
            toast('Replay run queued.', true);
            await refreshRuns();
            await loadRun(run.id);
        } catch (error) {
            toast(error.message);
        }
    }

    async function loadRun(runId) {
        if (!state.execPlanId) return;
        clearTimeout(state.execTimer);
        state.execTimer = null;
        state.execRunId = runId;
        const base = repoPath('/replay/plans/' + state.execPlanId + '/runs/' + runId);
        let detail;
        try {
            detail = await request(base);
        } catch (error) {
            if (state.execRunId === runId) toast(error.message);
            return;
        }
        if (state.execRunId !== runId) return;
        const wasActive = state.runBundle && !isTerminalRun(state.runBundle.run.status);
        state.runBundle = detail;
        if (isTerminalRun(detail.run.status)) {
            if (!state.certificate || state.certificate.runId !== runId) {
                try {
                    state.certificate = await request(base + '/certificate');
                } catch (error) {
                    state.certificate = null;
                }
                if (state.execRunId !== runId) return;
            }
            if (wasActive) {
                toast(detail.run.status === 'COMPLETED'
                    ? 'Replay run completed.'
                    : 'Replay run ended ' + detail.run.status + '.', detail.run.status === 'COMPLETED');
            }
            if (state.tab === 'execution') renderExecutionPanel();
            safe(refreshPlans());
            refreshReportQuietly();
        } else {
            if (state.tab === 'execution') renderExecutionPanel();
            state.execTimer = setTimeout(() => safe(loadRun(runId)), 3000);
        }
    }

    async function refreshReportQuietly() {
        if (!state.execPlanId) return;
        try {
            state.report = await request(repoPath('/replay/plans/' + state.execPlanId + '/report'));
            $('tab-report').disabled = false;
        } catch (ignored) {
            /* report refresh is best effort; the certificate stays authoritative */
        }
    }

    async function highlightScenario(scenarioId) {
        try {
            let nodeIds = state.scenarioNodeCache.get(scenarioId);
            if (!nodeIds) {
                const detail = await request(repoPath('/scenarios/' + scenarioId));
                nodeIds = new Set();
                if (detail.scenario && detail.scenario.entryNodeId) nodeIds.add(detail.scenario.entryNodeId);
                (detail.links || []).forEach((link) => nodeIds.add(link.nodeId));
                state.scenarioNodeCache.set(scenarioId, nodeIds);
            }
            state.highlightNodeIds = new Set(nodeIds);
            applyHighlight();
            toast(nodeIds.size
                ? 'Highlighted ' + nodeIds.size + ' node(s) linked to this scenario.'
                : 'This scenario has no linked graph nodes yet.', nodeIds.size > 0);
        } catch (error) {
            toast(error.message);
        }
    }

    function applyHighlight() {
        applySelectionState();
    }

    function renderExecutionPanel() {
        const body = $('inspector-body');
        if (!state.repo || state.repo.status !== 'READY' || !state.execPlanId) {
            body.innerHTML = '<div class="empty-panel"><h3>No replay plan</h3>' +
                '<p>Open or create a replay plan, then start a behaviour replay. Runs build both sides in disposable containers; nothing executes inside the server process.</p></div>';
            return;
        }
        const report = state.report && state.report.planId === state.execPlanId ? state.report : null;
        const title = report
            ? esc(report.baseline.name) + ' → ' + esc(report.candidate.name)
            : 'Replay plan ' + esc(String(state.execPlanId).slice(0, 8));
        const active = state.runBundle && !isTerminalRun(state.runBundle.run.status);
        const previousProfile = $('exec-profile') ? $('exec-profile').value : 'FULL';
        const previousExclusions = $('exec-exclusions') ? $('exec-exclusions').value : '';

        const runItems = state.runs.map((run) => {
            const selected = state.runBundle && state.runBundle.run.id === run.id;
            return '<div class="exec-result' + (selected ? ' active' : '') + '" data-run="' + esc(run.id) + '">' +
                '<div class="row"><span class="name">' + esc(run.profile) + ' profile</span>' +
                '<span>' + statusChip(run.evaluationStatus) + ' ' + statusChip(run.status) + '</span></div>' +
                '<div class="meta">' + esc(String(run.id).slice(0, 8)) + ' · ' +
                esc(run.errorCode || 'no error code') +
                (run.createdAt ? ' · ' + esc(run.createdAt) : '') + '</div></div>';
        }).join('');

        body.innerHTML =
            '<div class="panel-head">' + kindBadge('REPLAY') + '<h2>' + title + '</h2>' +
            '<div class="qname">Executed evidence only · plan ' + esc(String(state.execPlanId).slice(0, 8)) +
            '</div></div>' +
            '<div class="inline-form">' +
            '<select id="exec-profile" class="control small">' +
            ['FULL', 'BUILD_AND_TESTS', 'BUILD_ONLY'].map((profile) =>
                '<option' + (profile === previousProfile ? ' selected' : '') + '>' + profile + '</option>').join('') +
            '</select>' +
            '<input id="exec-exclusions" class="control" placeholder="Ignore JSON body fields (comma separated)" value="' +
            esc(previousExclusions) + '">' +
            '<button type="button" id="exec-start" class="primary small"' + (active ? ' disabled' : '') +
            '>Start replay</button>' +
            '<div class="muted" style="font-size:10px;line-height:1.5">Containers run non-root with a read-only root, capped CPU and memory, and are removed on success, failure or timeout. Builds and tests have no network access and use a preloaded Maven cache. Only predefined stages execute; scenario payloads never become shell commands.</div>' +
            '</div>' +
            '<section class="section"><div class="section-title">Runs (' + state.runs.length + ')</div>' +
            (runItems || '<div class="result-empty">No runs yet. A run builds both sides, executes selected tests and replays API scenarios.</div>') +
            '</section>' +
            (state.runBundle ? renderRunDetail(state.runBundle) : '') +
            (state.certificate && state.runBundle && state.certificate.runId === state.runBundle.run.id
                ? renderCertificate(state.certificate) : '');

        if ($('exec-start')) $('exec-start').addEventListener('click', () => safe(startRun()));
        body.querySelectorAll('[data-run]').forEach((item) => {
            item.addEventListener('click', () => safe(loadRun(item.dataset.run)));
        });
        body.querySelectorAll('[data-exec-highlight]').forEach((button) => {
            button.addEventListener('click', () => safe(highlightScenario(button.dataset.execHighlight)));
        });
        body.querySelectorAll('[data-exec-clear]').forEach((button) => {
            button.addEventListener('click', () => {
                state.highlightNodeIds = new Set();
                applyHighlight();
            });
        });
        body.querySelectorAll('[data-exec-load]').forEach((button) => {
            button.addEventListener('click', () => safe(loadRun(button.dataset.execLoad)));
        });
    }

    function renderRunDetail(bundle) {
        const run = bundle.run;
        const steps = (bundle.steps || []).map((step) =>
            '<div class="exec-step"><div class="row"><span class="phase">' + esc(step.side) + ' · ' +
            esc(step.phase) + '</span><span>' + statusChip(step.status) + '</span></div>' +
            '<div class="meta">' + (step.exitCode == null ? 'exit –' : 'exit ' + step.exitCode) +
            ' · ' + (step.durationMs == null ? '–' : step.durationMs + ' ms') +
            (step.detail ? ' · ' + esc(step.detail) : '') + '</div>' +
            (step.log ? '<details><summary>Log evidence</summary><pre>' + esc(step.log) + '</pre></details>' : '') +
            '</div>').join('');
        const results = (bundle.scenarioResults || []).map((result) =>
            '<div class="exec-result"><div class="row"><span class="name">' + esc(result.scenarioName) + '</span>' +
            '<span>' + statusChip(result.outcome) + (result.comparison ? ' ' + statusChip(result.comparison) : '') +
            '</span></div>' +
            '<div class="meta">' + esc(result.side) +
            ' · HTTP ' + (result.httpStatus == null ? '–' : result.httpStatus) +
            ' · ' + (result.durationMs == null ? '–' : result.durationMs + ' ms') +
            (result.errorCode ? ' · ' + esc(result.errorCode) : '') +
            (result.detail ? ' · ' + esc(result.detail) : '') + '</div>' +
            '<div class="actions"><button class="ghost small" data-exec-highlight="' + esc(result.scenarioId) +
            '">Highlight in graph</button></div></div>').join('');
        const invariants = (bundle.invariantResults || []).map((item) =>
            '<div class="exec-result"><div class="row"><span class="name">' + esc(item.invariantName) +
            '</span>' + statusChip(item.status) + '</div><div class="meta">' + esc(item.side) + ' · ' +
            esc(item.scenarioName) + (item.detail ? ' · ' + esc(item.detail) : '') + '</div></div>').join('');

        return '<section class="section"><div class="section-title">Run detail</div>' +
            '<div class="report-summary">' + execStat(run.profile, 'Profile') + execStat(run.status, 'Run') +
            execStat(run.evaluationStatus, 'Evaluation') + '</div>' +
            (run.errorCode ? '<div class="finding" style="--fc:#f87171"><div class="title">' + esc(run.errorCode) +
                '</div><div class="detail">' + esc(run.errorMessage || '') + '</div></div>' : '') +
            (steps || '<div class="result-empty">No steps recorded yet.</div>') +
            (results ? '<div class="section-title" style="margin-top:10px">Scenario outcomes</div>' + results +
                '<div class="action-row"><button data-exec-clear="true">Clear graph highlight</button></div>' : '') +
            (invariants ? '<div class="section-title" style="margin-top:10px">Invariants</div>' + invariants : '') +
            (run.jsonFieldExclusions && run.jsonFieldExclusions.length
                ? '<div class="muted" style="font-size:10px;margin-top:6px">Body fields ignored: ' +
                    esc(run.jsonFieldExclusions.join(', ')) + '</div>'
                : '') +
            '</section>';
    }

    function execList(title, items, cls) {
        const rows = (items || []).map((item) =>
            '<div' + (cls ? ' class="' + cls + '"' : '') + '>' + esc(item) + '</div>').join('');
        return '<div class="muted" style="font-size:10px;margin-top:8px">' + esc(title) + '</div>' +
            (rows ? '<div class="exec-list">' + rows + '</div>' : '<div class="result-empty">None.</div>');
    }

    function renderCertificate(cert) {
        const env = cert.environment || {};
        const envValue = (value) => value === null || value === undefined || value === '' ? 'unknown' : value;
        const envFlag = (value) => value === null || value === undefined ? 'unknown' : value ? 'yes' : 'no';
        const envRows = [
            ['Profile', envValue(env.profile)], ['Image', envValue(env.image)], ['Network', envValue(env.networkMode)],
            ['User', envValue(env.containerUser)], ['CPUs', envValue(env.cpus)], ['Memory', envValue(env.memory)],
            ['PIDs', envValue(env.pidsLimit)], ['Root read-only', envFlag(env.rootFilesystemReadOnly)],
            ['Offline builds', envFlag(env.buildsOffline)], ['Isolated cache', envFlag(env.dependencyCacheIsolated)],
            ['Policy', envValue(env.policyVersion)],
            ['Ignored fields', (env.jsonFieldExclusions || []).join(', ') || 'none']
        ].map((pair) => '<dt>' + esc(pair[0]) + '</dt><dd>' + esc(String(pair[1])) + '</dd>').join('');
        const source = (ref) => ref
            ? esc(ref.originalFilename) + ' · ' + ref.sizeBytes + ' B · sha256 ' + esc(ref.sha256)
            : 'missing';
        const tests = (cert.testResults || []).map((test) =>
            '<div class="exec-result"><div class="row"><span class="name">' + esc(test.side) + ' tests</span>' +
            statusChip(test.status) + '</div>' +
            (test.detail ? '<div class="meta">' + esc(test.detail) + '</div>' : '') + '</div>').join('');
        const invariants = (cert.invariants || []).map((item) =>
            '<div class="exec-result"><div class="row"><span class="name">' + esc(item.invariantName) +
            '</span>' + statusChip(item.status) + '</div><div class="meta">' + esc(item.side) + ' · ' +
            esc(item.scenarioName) + (item.detail ? ' · ' + esc(item.detail) : '') + '</div></div>').join('');

        return '<section class="section"><div class="section-title">Replay certificate</div>' +
            '<div class="report-summary">' + execStat(cert.status, 'Run') +
            execStat(cert.evaluationStatus, 'Evaluation') +
            execStat((cert.executedScenarios || []).length, 'Executed') + '</div>' +
            '<div class="exec-list" style="margin-top:6px"><div>Baseline: ' + source(cert.baselineSource) +
            '</div><div>Candidate: ' + source(cert.candidateSource) + '</div></div>' +
            execList('Executed scenarios', cert.executedScenarios, 'good') +
            execList('Unverified scenarios (never executed)', cert.unverifiedScenarios, 'warn') +
            execList('Behaviour differences', cert.behaviourDifferences) +
            execList('New failures', cert.newFailures, 'bad') +
            execList('Fixes', cert.fixes, 'good') +
            execList('Execution errors', cert.executionErrors, 'bad') +
            (tests ? '<div class="section-title" style="margin-top:10px">Test results</div>' + tests : '') +
            (invariants ? '<div class="section-title" style="margin-top:10px">Invariant results</div>' + invariants : '') +
            '<div class="section-title" style="margin-top:10px">Environment</div><dl class="exec-env">' + envRows + '</dl>' +
            execList('Limitations', cert.limitations) +
            '<div class="action-row"><button data-exec-load="' + esc(cert.runId) + '">Reload run</button></div></section>';
    }

    /* -------------------------------------------------------- interactions */

    async function createScenario() {
        if (!state.repo || state.repo.status !== 'READY') {
            toast('A READY repository is required.');
            return;
        }
        const name = $('scenario-name').value.trim();
        if (!name) {
            toast('Scenario name is required.');
            return;
        }
        try {
            const summary = await request(repoPath('/scenarios'), {
                method: 'POST',
                json: { name, type: $('scenario-type').value }
            });
            $('scenario-name').value = '';
            refreshScenarioSummary(summary);
            await openScenario(summary.id, true);
            toast('Scenario created.', true);
        } catch (error) {
            toast(error.message);
        }
    }

    async function createVersion() {
        if (!state.repo || state.repo.status !== 'READY') {
            toast('A READY repository is required.');
            return;
        }
        const name = $('version-name').value.trim();
        if (!name) {
            toast('Version label is required.');
            return;
        }
        try {
            const version = await request(repoPath('/replay/versions'), {
                method: 'POST',
                json: { role: $('version-role').value, name }
            });
            state.versions.push(version);
            $('version-name').value = '';
            renderVersions();
            toast('Version added.', true);
        } catch (error) {
            toast(error.message);
        }
    }

    async function createPlan() {
        if (!state.repo || state.repo.status !== 'READY') return;
        const baselineVersionId = $('plan-baseline').value;
        const candidateVersionId = $('plan-candidate').value;
        if (!baselineVersionId || !candidateVersionId) {
            toast('Both a baseline and a candidate version are required.');
            return;
        }
        try {
            const plan = await request(repoPath('/replay/plans'), {
                method: 'POST',
                json: { baselineVersionId, candidateVersionId }
            });
            state.plans.unshift(plan);
            renderPlans();
            await loadReport(plan.id);
            toast('Replay plan created from captured evidence.', true);
        } catch (error) {
            toast(error.message);
        }
    }

    function bindInspectorActions() {
        $('inspector-body').addEventListener('click', (event) => {
            const nodeEl = event.target.closest('[data-node]');
            if (nodeEl && nodeEl.dataset.node) {
                safe(selectNode(nodeEl.dataset.node));
                return;
            }
            const actionEl = event.target.closest('[data-act]');
            if (!actionEl) return;
            const act = actionEl.dataset.act;
            if (['callers', 'impact', 'flow', 'tests', 'target', 'paths'].includes(act) &&
                (!state.selectedNodeId || state.selectedGroupId)) {
                toast('Select a single class, method or endpoint node first.');
                return;
            }
            if (act === 'callers') {
                safe(setView('CALLS'));
            } else if (act === 'impact') {
                safe(setView('IMPACT'));
            } else if (act === 'flow') {
                const summary = state.nodeCache.get(state.selectedNodeId);
                if (!summary || summary.kind !== 'API_ENDPOINT') {
                    toast('Request flow requires an API_ENDPOINT node.');
                    return;
                }
                state.flowRoot = summary;
                safe(setView('FLOW'));
            } else if (act === 'flow-picker') {
                state.flowRoot = null;
                safe(renderFlowPicker());
            } else if (act === 'target') {
                state.pathTarget = state.selectedNodeId;
                const summary = state.nodeCache.get(state.pathTarget);
                toast('Path target set to ' + (summary ? summary.name : state.pathTarget) + '.', true);
                const detail = state.detailCache.get(state.selectedNodeId);
                if (detail) showInspectorHtml(renderNodeHtml(detail));
            } else if (act === 'paths') {
                safe(tracePaths());
            } else if (act === 'tests') {
                const nodeId = state.selectedNodeId;
                if (!nodeId) return;
                const depth = Number($('depth-select').value);
                safe(request(repoPath('/graph/nodes/' + nodeId + '/affected-tests?depth=' + depth))
                    .then((result) => {
                        state.affected = { nodeId, tests: result.tests || [], count: result.count || 0 };
                        const detail = state.detailCache.get(nodeId);
                        if (detail) showInspectorHtml(renderNodeHtml(detail));
                    }));
            } else if (act === 'link') {
                if (!state.scenario) {
                    toast('Create or open a scenario first.');
                    setTab('scenario');
                    return;
                }
                setTab('scenario');
            }
        });
    }

    /* -------------------------------------------------------------- wiring */

    function showInspectorHtmlPlaceholder() {
        showInspectorHtml('<div class="empty-panel"><h3>No node selected</h3>' +
            '<p>Click a node in the graph to inspect its file, line range, annotations, dependencies and evidence.</p>' +
            '<p class="muted">Architecture views group real repository types. Package and file nodes aggregate types without inventing edges.</p></div>');
    }

    function bindEvents() {
        $('auth-tab-login').addEventListener('click', () => setAuthMode('login'));
        $('auth-tab-register').addEventListener('click', () => setAuthMode('register'));
        $('auth-form').addEventListener('submit', submitAuth);
        $('logout-btn').addEventListener('click', signOut);

        $('upload-btn').addEventListener('click', () => $('upload-input').click());
        $('upload-input').addEventListener('change', (event) => {
            const file = event.target.files && event.target.files[0];
            safe(uploadRepository(file));
        });
        $('repo-select').addEventListener('change', (event) => {
            if (event.target.value) safe(openRepository(event.target.value));
        });

        document.querySelectorAll('#view-tabs button').forEach((button) => {
            button.addEventListener('click', () => safe(setView(button.dataset.view)));
        });
        $('group-select').addEventListener('change', (event) => {
            state.groupBy = event.target.value;
            safe(renderArchitecture(true));
        });
        $('depth-select').addEventListener('change', () => {
            if (state.view === 'FLOW' && state.flowRoot) safe(renderFlow(state.flowRoot));
            else if (state.view === 'CALLS' || state.view === 'IMPACT') safe(renderView(false));
        });
        const zoomBy = (factor) => {
            state.userAdjusted = true;
            svg.transition().duration(180).call(zoom.scaleBy, factor);
        };
        $('zoom-in').addEventListener('click', () => zoomBy(1.3));
        $('zoom-out').addEventListener('click', () => zoomBy(0.77));
        $('fit-btn').addEventListener('click', () => fitGraph(false));

        $('node-search').addEventListener('input', () => {
            clearTimeout(searchTimer);
            const query = $('node-search').value.trim();
            if (!query) {
                $('search-results').innerHTML = '<div class="result-empty">Type at least two characters.</div>';
                return;
            }
            if (query.length < 2) return;
            searchTimer = setTimeout(() => safe(searchNodes(query)), 260);
        });

        $('cycles-btn').addEventListener('click', () => safe(showCycles()));
        $('scenario-create').addEventListener('click', () => safe(createScenario()));
        $('version-create').addEventListener('click', () => safe(createVersion()));
        $('plan-create').addEventListener('click', () => safe(createPlan()));

        $('tab-inspector').addEventListener('click', () => setTab('inspector'));
        $('tab-scenario').addEventListener('click', () => setTab('scenario'));
        $('tab-report').addEventListener('click', () => setTab('report'));
        $('tab-execution').addEventListener('click', () => setTab('execution'));

        bindInspectorActions();
        window.addEventListener('resize', () => {
            if (backdropRect) {
                backdropRect.attr('width', width()).attr('height', height());
            }
            clearTimeout(resizeTimer);
            resizeTimer = setTimeout(() => {
                if (state.graphNodes.length) fitGraph(true);
            }, 220);
        });
    }

    async function searchNodes(query) {
        if (!state.repo || state.repo.status !== 'READY') return;
        try {
            const page = await request(repoPath('/graph/nodes?q=' + encodeURIComponent(query) + '&size=40'));
            const results = page.content || [];
            const list = $('search-results');
            if (!results.length) {
                list.innerHTML = '<div class="result-empty">No matching nodes with stored evidence.</div>';
                return;
            }
            list.innerHTML = '';
            results.forEach((node) => {
                const item = document.createElement('div');
                item.className = 'result-item';
                item.innerHTML = '<div class="row"><span class="name">' + esc(node.name) + '</span>' +
                    kindBadge(node.kind) + '</div><div class="meta">' + esc(node.filePath) + ':' +
                    node.startLine + ' · ' + esc(node.packageName || '') + '</div>';
                item.addEventListener('click', () => safe(selectNode(node.id, node)));
                list.appendChild(item);
            });
        } catch (error) {
            toast(error.message);
        }
    }

    async function boot() {
        initGraph();
        bindEvents();
        setAuthMode('login');
        showInspectorHtmlPlaceholder();
        const stored = sessionStorage.getItem('waskel.session');
        if (stored) {
            try {
                state.session = JSON.parse(stored);
            } catch (error) {
                sessionStorage.removeItem('waskel.session');
            }
        }
        if (!state.session) {
            showAuth();
            return;
        }
        showApp();
        $('search-results').innerHTML = '<div class="result-empty">Type at least two characters.</div>';
        try {
            await loadRepositories();
        } catch (error) {
            if (error.status === 401) return;
            toast(error.message);
        }
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', () => safe(boot()));
    } else {
        safe(boot());
    }
})();
