import 'dart:async';

import 'package:material_ui/material_ui.dart';
import 'bank_api.dart';

void main() => runApp(BankApp(api: BankApi.configured()));

class BankApp extends StatefulWidget {
  const BankApp({super.key, required this.api});
  final BankApi api;

  @override
  State<BankApp> createState() => _BankAppState();
}

class _BankAppState extends State<BankApp> {
  Session? session;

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
    home: session == null
        ? LoginPage(
            api: widget.api,
            onLogin: (value) => setState(() => session = value),
          )
        : BankPage(
            api: widget.api,
            session: session!,
            onLogout: () => setState(() => session = null),
          ),
  );
}

class LoginPage extends StatefulWidget {
  const LoginPage({super.key, required this.api, required this.onLogin});
  final BankApi api;
  final ValueChanged<Session> onLogin;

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
      if (mounted) widget.onLogin(session);
    } on BankFailure catch (error) {
      if (mounted) setState(() => _error = error.message);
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
    required this.onLogout,
    this.pollInterval = const Duration(seconds: 3),
  });
  final BankApi api;
  final Session session;
  final VoidCallback onLogout;
  final Duration pollInterval;

  @override
  State<BankPage> createState() => _BankPageState();
}

class _BankPageState extends State<BankPage> {
  final _account = TextEditingController();
  final _amount = TextEditingController();
  final _destination = TextEditingController();
  late final Timer _poll;
  bool _checkingLeader = false;
  String _leader = 'Consultando…';
  String? _notice;
  bool _error = false;
  bool _busy = false;
  Json? _balance;

  @override
  void initState() {
    super.initState();
    unawaited(_updateLeader());
    _poll = Timer.periodic(
      widget.pollInterval,
      (_) => unawaited(_updateLeader()),
    );
  }

  Future<void> _updateLeader() async {
    if (_checkingLeader) return;
    _checkingLeader = true;
    try {
      final id = await widget.api.leader(widget.session.agency);
      if (mounted) {
        setState(
          () => _leader = id == null ? 'Eleição em andamento' : 'Agência $id',
        );
      }
    } on BankFailure {
      if (mounted) setState(() => _leader = 'Indisponível');
    } finally {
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
            _balance = null;
            _notice = result['status'] == 'PUBLISHED'
                ? 'Transferência publicada. O crédito será processado pela agência de destino.'
                : 'Transferência concluída.';
          });
        }
      } else {
        final account = action == 'balance'
            ? await widget.api.balance(widget.session, number)
            : await widget.api.movement(
                widget.session,
                number,
                parseCents(_amount.text),
                action == 'withdraw',
              );
        if (mounted) setState(() => _balance = account);
      }
    } on BankFailure catch (error) {
      if (mounted) {
        setState(() {
          _error = true;
          _notice = error.message;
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
          onPressed: _busy ? null : widget.onLogout,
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
          if (_balance case final data?)
            Card(
              child: ListTile(
                title: Text(
                  'Conta ${data['accountNumber']} • ${data['holderName']}',
                ),
                subtitle: Text(
                  'Saldo confirmado: ${money(((data['balance'] as num) * 100).round())}',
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
        ],
      ),
    ),
  );
}
