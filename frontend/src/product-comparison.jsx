import { money } from './assistant-data'

export default function ProductComparison({ comparison }) {
  return (
    <div className="comparison-table" tabIndex={0} role="region" aria-label="Scrollable product comparison">
      <table>
        <caption className="sr-only">Selected product comparison</caption>
        <thead><tr><th scope="col">Specification</th>{comparison.products.map(product =>
          <th scope="col" key={product.id}>{product.name}</th>)}</tr></thead>
        <tbody>
          <tr><th scope="row">Price</th>{comparison.products.map(product =>
            <td key={product.id}>{money(product.unitPrice, product.currency)}</td>)}</tr>
          <tr><th scope="row">In stock</th>{comparison.products.map(product =>
            <td key={product.id}>{product.stockQuantity}</td>)}</tr>
          {comparison.specKeys.map(key => <tr key={key}><th scope="row">{key}</th>
            {comparison.products.map(product => <td key={product.id}>{product.specs[key] ?? '—'}</td>)}
          </tr>)}
        </tbody>
      </table>
    </div>
  )
}
