(function () {
  if (window !== window.top) return;

  // Taken before the test runs: some tests replace these or change the URL.
  const Request = window.XMLHttpRequest;
  const id = location.pathname + location.search + location.hash;

  window.__report = function (result) {
    const request = new Request();
    request.open("POST", "http://web-platform.test:18800/result");
    request.onload = () => {
      if (request.responseText) location.replace(request.responseText);
    };
    request.send(JSON.stringify({ id, ...result }));
  };

  setup({ output: false });
  add_completion_callback((tests, harness) => {
    window.__report({
      status: harness.status,
      message: harness.message,
      subtests: tests.map((t) => [t.name, t.status, t.message]),
    });
  });
})();
