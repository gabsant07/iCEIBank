import 'dart:async';

import 'package:material_ui/material_ui.dart';
import 'bank_api.dart';
import 'offline_banking.dart';
import 'offline_store.dart';
import 'session_store.dart';

void main() => runApp(
  BankApp(api: BankApi.configured(), sessionStore: const SessionStore()),
);

class BankApp extends StatefulWidget {
  const BankApp({
    super.key,
    required this.api,
    this.sessionStore,
    this.openStore = OfflineStore.open,
  });
  final BankApi api;
  final SessionStore? sessionStore;
  final Future<OfflineStore> Function() openStore;

  @override
  State<BankApp> createState() => _BankAppState();
}

class _BankAppState extends State<BankApp> {
  Session? session;
  Future<OfflineStore>? _store;
  bool _restoring = false;

  @override
  void initState() {
    super.initState();
    if (widget.sessionStore != null) {
      _restoring = true;
      unawaited(_restore());
    }
  }

  Future<void> _restore() async {
    Session? restored;
    try {
      restored = await widget.sessionStore!.load(widget.api);
    } on Exception {
      // A new online login is required when Android cannot restore the token.
    }
    if (mounted) {
      setState(() {
        session = restored;
        _restoring = false;
      });
    }
  }

  Future<void> _login(Session value) async {
    await widget.sessionStore?.save(widget.api, value);
    if (mounted) setState(() => session = value);
  }

  Future<void> _logout() async {
    await widget.sessionStore?.clear(widget.api);
    if (mounted) setState(() => session = null);
  }

  @override
  void dispose() {
    widget.api.close();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => MaterialApp(
    title: 'iCEIBank',
    theme: ThemeData(
      colorScheme: ColorScheme.fromSeed(seedColor: const Color(0xff065e50)),
    ),
    home: _restoring
        ? const Scaffold(body: Center(child: CircularProgressIndicator()))
        : session == null
        ? LoginPage(api: widget.api, onLogin: _login)
        : FutureBuilder<OfflineStore>(
            future: _store ??= widget.openStore(),
            builder: (context, snapshot) {
              if (snapshot.hasError) {
                return const Scaffold(
                  body: Center(
                    child: Text(
                      'Não foi possível abrir o armazenamento local.',
                    ),
                  ),
                );
              }
              if (!snapshot.hasData) {
                return const Scaffold(
                  body: Center(child: CircularProgressIndicator()),
                );
              }
              return BankPage(
                key: ValueKey(session),
                api: widget.api,
                session: session!,
                store: snapshot.requireData,
                onLogout: _logout,
              );
            },
          ),
  );
}

class LoginPage extends StatefulWidget {
  const LoginPage({super.key, required this.api, required this.onLogin});
  final BankApi api;
  final Future<void> Function(Session) onLogin;

  @override
  State<LoginPage> createState() => _LoginPageState();
}

class _LoginPageState extends State<LoginPage> {
  final _username = TextEditingController();
  final _password = TextEditingController();
  int _agency = 0;
  bool _busy = false;
  String? _error;

  Future<void> _submit() async {
    if (_username.text.trim().isEmpty || _password.text.isEmpty) {
      setState(() => _error = 'Preencha usuário e senha.');
      return;
    }
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      final session = await widget.api.login(
        _agency,
        _username.text.trim(),
        _password.text,
      );
      if (mounted) await widget.onLogin(session);
    } on BankFailure catch (error) {
      if (mounted) setState(() => _error = error.message);
    } on Exception {
      if (mounted) {
        setState(
          () => _error = 'Não foi possível salvar a sessão no aparelho.',
        );
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  void dispose() {
    _username.dispose();
    _password.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: const Text('iCEIBank')),
    body: SafeArea(
      child: ListView(
        padding: const EdgeInsets.all(20),
        children: [
          Text(
            'Acesso à agência',
            style: Theme.of(context).textTheme.headlineMedium,
          ),
          DropdownButtonFormField<int>(
            initialValue: _agency,
            decoration: const InputDecoration(labelText: 'Agência'),
            items: List.generate(
              widget.api.agencies.length,
              (id) => DropdownMenuItem(value: id, child: Text('Agência $id')),
            ),
            onChanged: _busy
                ? null
                : (value) => setState(() => _agency = value!),
          ),
          TextField(
            controller: _username,
            decoration: const InputDecoration(labelText: 'Usuário'),
          ),
          TextField(
            controller: _password,
            obscureText: true,
            decoration: const InputDecoration(labelText: 'Senha'),
          ),
          const SizedBox(height: 16),
          FilledButton(
            onPressed: _busy ? null : _submit,
            child: Text(_busy ? 'Entrando…' : 'Entrar'),
          ),
          if (_error != null)
            Text(
              _error!,
              style: TextStyle(color: Theme.of(context).colorScheme.error),
            ),
        ],
      ),
    ),
  );
}

class BankPage extends StatefulWidget {
  const BankPage({
    super.key,
    required this.api,
    required this.session,
    required this.store,
    required this.onLogout,
    this.pollInterval = const Duration(seconds: 3),
  });
  final BankApi api;
  final Session session;
  final OfflineStore store;
  final Future<void> Function() onLogout;
  final Duration pollInterval;

  @override
  State<BankPage> createState() => _BankPageState();
}

class _BankPageState extends State<BankPage> {
  final _account = TextEditingController();
  final _amount = TextEditingController();
  final _destination = TextEditingController();
  late final Timer _poll;
  late final OfflineBanking _banking;
  bool _checkingLeader = false;
  String _leader = 'Consultando…';
  List<LeaderObservation> _leadership = const [];
  String? _notice;
  bool _error = false;
  bool _busy = false;

  @override
  void initState() {
    super.initState();
    _banking = OfflineBanking(widget.api, widget.session, widget.store);
    _banking.addListener(_onBanking);
    unawaited(_startBanking());
    unawaited(_updateLeader());
    _poll = Timer.periodic(
      widget.pollInterval,
      (_) => unawaited(_updateLeader()),
    );
  }

  Future<void> _startBanking() async {
    try {
      await _banking.start();
      if (mounted && _account.text.isEmpty) {
        final data = _banking.current;
        if (data != null) _account.text = data.number.toString();
      }
    } on Exception {
      if (mounted) {
        setState(() {
          _notice = 'Não foi possível carregar as operações salvas.';
          _error = true;
        });
      }
    }
  }

  void _onBanking() {
    if (mounted) setState(() {});
  }

  Future<void> _signOut() async {
    setState(() => _busy = true);
    try {
      await widget.onLogout();
    } on Exception {
      if (mounted) {
        setState(() {
          _notice = 'Não foi possível remover a sessão local.';
          _error = true;
        });
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _updateLeader() async {
    if (_checkingLeader) return;
    _checkingLeader = true;
    int? observed;
    try {
      final id = await widget.api.leader(widget.session.agency);
      observed = id;
      if (mounted) {
        setState(
          () => _leader = id == null ? 'Eleição em andamento' : 'Agência $id',
        );
      }
    } on BankFailure {
      if (mounted) setState(() => _leader = 'Indisponível');
    } finally {
      try {
        if (mounted) {
          final history = await widget.store.leadership(
            _banking.scope,
            leader: observed,
          );
          if (mounted) setState(() => _leadership = history);
        }
      } on Exception {
        // The live leader remains available if local history cannot be read.
      }
      _checkingLeader = false;
    }
  }

  int _number(TextEditingController controller) {
    final value = int.tryParse(controller.text.trim());
    if (value == null || value <= 0) {
      throw const FormatException('Digite um número de conta válido.');
    }
    return value;
  }

  Future<void> _action(String action) async {
    setState(() {
      _notice = null;
      _error = false;
      _busy = true;
    });
    try {
      final number = _number(_account);
      if (action == 'transfer') {
        final result = await widget.api.transfer(
          widget.session,
          number,
          _number(_destination),
          parseCents(_amount.text),
        );
        if (mounted) {
          setState(() {
            _notice = result['status'] == 'PENDING'
                ? 'Decisão registrada; há confirmação pendente de uma agência. Não repita a transferência.'
                : result['status'] == 'PUBLISHED'
                ? 'Transferência publicada. O crédito será processado pela agência de destino.'
                : 'Transferência concluída.';
          });
        }
        try {
          await _banking.lookup(number);
        } on BankFailure {
          // A failed balance refresh must not mask a successful transfer.
        }
      } else if (action == 'balance') {
        await _banking.lookup(number);
      } else {
        await _banking.enqueue(
          number,
          parseCents(_amount.text),
          action == 'withdraw',
        );
        if (mounted) {
          _amount.clear();
          setState(
            () => _notice =
                'Operação registrada no aparelho. Acompanhe o status abaixo.',
          );
        }
      }
    } on BankFailure catch (error) {
      if (mounted) {
        setState(() {
          _error = true;
          _notice =
              action == 'transfer' && (error.status == 0 || error.status >= 500)
              ? 'Resultado da transferência não confirmado. Consulte saldo e histórico antes de tentar novamente.'
              : error.message;
        });
      }
    } on FormatException catch (error) {
      if (mounted) {
        setState(() {
          _error = true;
          _notice = error.message;
        });
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  void dispose() {
    _poll.cancel();
    _banking.removeListener(_onBanking);
    _banking.dispose();
    _account.dispose();
    _amount.dispose();
    _destination.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(
      title: Text('iCEIBank • Agência ${widget.session.agency}'),
      actions: [
        IconButton(
          onPressed: _busy ? null : _signOut,
          tooltip: 'Sair',
          icon: const Icon(Icons.logout),
        ),
      ],
    ),
    body: SafeArea(
      child: ListView(
        padding: const EdgeInsets.all(16),
        children: [
          Card(
            child: ListTile(
              leading: const Icon(Icons.hub),
              title: const Text('Agência líder'),
              subtitle: Text(_leader),
            ),
          ),
          ExpansionTile(
            title: const Text('Histórico de líderes'),
            subtitle: const Text('Trocas observadas neste app'),
            children: [
              if (_leadership.isEmpty)
                const ListTile(title: Text('Nenhuma liderança observada.')),
              for (final entry in _leadership)
                ListTile(
                  title: Text('Líder: agência ${entry.agency}'),
                  subtitle: Text(entry.observedAt.toString().split('.').first),
                ),
            ],
          ),
          TextField(
            controller: _account,
            keyboardType: TextInputType.number,
            decoration: const InputDecoration(labelText: 'Conta'),
          ),
          const SizedBox(height: 8),
          OutlinedButton(
            onPressed: _busy ? null : () => _action('balance'),
            child: const Text('Consultar saldo'),
          ),
          if (_banking.needsLogin)
            const Text(
              'Sincronização pausada: entre novamente para retomar as operações salvas.',
            ),
          if (_banking.offline)
            const Text(
              'Agência indisponível. Dados e operações locais continuam acessíveis.',
            ),
          if (_banking.localError case final message?) Text(message),
          if (_banking.current case final data?)
            Card(
              child: ListTile(
                title: Text('Conta ${data.number} • ${data.name}'),
                subtitle: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text('Último saldo confirmado: ${money(data.cents)}'),
                    if (_banking.operations.any(
                      (o) =>
                          o.account == data.number &&
                          o.state == OperationState.pending,
                    ))
                      Text(
                        'Saldo provisório: ${money(_banking.provisionalCents)}',
                      ),
                  ],
                ),
              ),
            ),
          TextField(
            controller: _amount,
            keyboardType: const TextInputType.numberWithOptions(decimal: true),
            decoration: const InputDecoration(labelText: 'Valor'),
          ),
          Wrap(
            spacing: 8,
            children: [
              FilledButton(
                onPressed: _busy ? null : () => _action('deposit'),
                child: const Text('Depositar'),
              ),
              FilledButton(
                onPressed: _busy ? null : () => _action('withdraw'),
                child: const Text('Sacar'),
              ),
            ],
          ),
          TextField(
            controller: _destination,
            keyboardType: TextInputType.number,
            decoration: const InputDecoration(labelText: 'Conta de destino'),
          ),
          OutlinedButton(
            onPressed: _busy ? null : () => _action('transfer'),
            child: const Text('Transferir'),
          ),
          if (_busy) const LinearProgressIndicator(),
          if (_notice != null)
            Padding(
              padding: const EdgeInsets.only(top: 12),
              child: Text(
                _notice!,
                style: TextStyle(
                  color: _error ? Theme.of(context).colorScheme.error : null,
                ),
              ),
            ),
          const SizedBox(height: 12),
          Text(
            'Operações no aplicativo',
            style: Theme.of(context).textTheme.titleMedium,
          ),
          for (final operation in _banking.operations.reversed)
            _operationCard(operation),
        ],
      ),
    ),
  );

  Widget _operationCard(Operation operation) {
    final status = switch (operation.state) {
      OperationState.pending => 'Pendente',
      OperationState.synchronized => 'Sincronizada',
      OperationState.conflict => 'Em conflito',
      OperationState.rejected => 'Rejeitada',
    };
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(12),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              '${operation.withdrawal ? "Saque" : "Depósito"} • ${money(operation.cents)} • Conta ${operation.account}',
            ),
            Text(status, style: const TextStyle(fontWeight: FontWeight.bold)),
            if (operation.message case final message?) Text(message),
            if (operation.state == OperationState.conflict)
              Wrap(
                spacing: 8,
                children: [
                  TextButton(
                    onPressed: () => _review(operation),
                    child: const Text('Revisar conflito'),
                  ),
                ],
              ),
          ],
        ),
      ),
    );
  }

  Future<void> _review(Operation operation) async {
    final snapshot = await widget.store.account(
      _banking.scope,
      operation.account,
    );
    if (!mounted) return;
    final choice = await showDialog<String>(
      context: context,
      builder: (context) => AlertDialog(
        title: const Text('Revisar conflito'),
        content: Text(
          'A operação não foi aplicada. Saldo confirmado no servidor: ${snapshot == null ? "indisponível" : money(snapshot.cents)}. Você pode reenviar a operação com os dados atualizados ou descartá-la.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, 'discard'),
            child: const Text('Descartar'),
          ),
          TextButton(
            onPressed: () => Navigator.pop(context),
            child: const Text('Fechar'),
          ),
          FilledButton(
            onPressed: snapshot == null
                ? null
                : () => Navigator.pop(context, 'retry'),
            child: const Text('Reenviar'),
          ),
        ],
      ),
    );
    if (!mounted) return;
    if (choice == 'retry' && snapshot != null) {
      await _banking.retry(operation, snapshot.vector);
    }
    if (choice == 'discard') await _banking.discard(operation);
  }
}
