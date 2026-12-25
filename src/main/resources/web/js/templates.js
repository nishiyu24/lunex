// コンピューターのページのひな形（PL-6c から Lunex Script）。中身は Java の試験 EditorTemplatesTest がコンピューターの宣言で検査する。
// code は ` で囲み、${ と \ は書かない（試験が文字のまま読む）。
export const Templates = {
    list: [
        {
            id: "basic",
            name: "Basic Structure (Hello World)",
            code: `public class Program : ComputerScript {
    public override void Main() {
        Console.WriteLine("Hello!");
        Server.Chat("Hello!");
    }
}
`
        },
        {
            id: "loop",
            name: "Loop Processing (wait between steps)",
            code: `public class Program : ComputerScript {
    public override void Main() {
        Count();
    }

    async Task Count() {
        for (int i = 1; i <= 5; i++) {
            Server.Chat($"Iteration: {i}");
            await Wait(20);
        }
    }
}
`
        },
        {
            id: "event",
            name: "Event Handling (network)",
            code: `public class Program : ComputerScript {
    public override void Main() {
        NetReceive += (senderIp, port, data) => {
            Console.WriteLine($"{senderIp}:{port} {data}");
        };
    }
}
`
        }
    ]
};
