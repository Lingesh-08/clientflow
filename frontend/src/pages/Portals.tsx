import { STATES, type Client } from "../api";
import { ErrorNote, Heading, Table, useData } from "../components";

export function ManagerPortal() {
  const { data, error } = useData<Client[]>("/clients");
  return (
    <>
      <Heading title="My clients">The companies assigned to you.</Heading>
      <ErrorNote message={error} />
      <Table head={["Client", "State"]} empty={data?.length === 0 && "No clients are assigned to you yet."}>
        {data?.map((c) => (
          <tr key={c.id}>
            <td>{c.name}</td>
            <td>{STATES[c.stateCode] ?? c.stateCode}</td>
          </tr>
        ))}
      </Table>
    </>
  );
}

export function ClientPortal({ agency }: { agency: string }) {
  const { data, error } = useData<Client[]>("/clients");
  const company = data?.[0];
  return (
    <>
      <Heading title={company?.name ?? "My company"}>Your workspace with {agency}.</Heading>
      <ErrorNote message={error} />
      {company && (
        <dl className="card facts">
          <dt>State</dt>
          <dd>{STATES[company.stateCode] ?? company.stateCode}</dd>
          <dt>Service provider</dt>
          <dd>{agency}</dd>
        </dl>
      )}
    </>
  );
}
